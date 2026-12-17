import { Component, ElementRef, computed, inject, signal, viewChild } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { HttpErrorResponse } from '@angular/common/http';
import { ROL_ETIQUETA, Session } from '../../../auth/session';
import { Topbar } from '../../../shared/topbar/topbar';
import { Sidebar } from '../../../shared/sidebar/sidebar';
import { Medicamento, mensajeDeError } from '../../../almacen/almacen-api';
import { formatoCaducidad } from '../../../almacen/solicitudes-almacen';
import { FARMACIA_MENU } from '../../farmacia-nav';
import { EntradaDirectaRenglon, FarmaciaApi, LoteFarmacia, PartidaEntradaDirecta } from '../../farmacia-api';
import { BuscadorMedicamento } from '../../buscador-medicamento/buscador-medicamento';
import { CantidadPiezas } from '../../../shared/cantidad-piezas/cantidad-piezas';
import { EscanerCamara } from '../../../shared/escaner-camara/escaner-camara';
import { leerGs1 } from '../../../shared/gs1';
import { Notificaciones } from '../../../shared/notificaciones/notificaciones';
import { cajasTexto } from './cajas';

type Renglon = PartidaEntradaDirecta & { nombre: string };

// Estante de lo que entró sin acomodar; se cambia después en "Pendientes de estante y código".
export const ESTANTE_PENDIENTE = 'PENDIENTE';

/** El número del lote sin las siglas que Intelisis le agrega: "W26M502 SAEAC" y "W26M502/SAEAC/SCC" → "W26M502". */
export function loteBase(lote: string): string {
  return lote.trim().toUpperCase().split(/[\s/]+/)[0] ?? '';
}

/**
 * Lista pegada (de Excel o de un texto): un renglón por lote con clave, lote, caducidad, piezas y, opcional, estante,
 * separados por tabulador, "|" o ";". La caducidad puede ser MM/AA (último día del mes), AAAA-MM o AAAA-MM-DD.
 */
export function leerLista(texto: string): { renglones: PartidaEntradaDirecta[]; errores: string[] } {
  const renglones: PartidaEntradaDirecta[] = [];
  const errores: string[] = [];
  texto.split(/\r?\n/).forEach((linea, i) => {
    if (!linea.trim() || linea.trim().startsWith('#')) return;
    const [clave, lote, cad, pz, estante] = linea.split(/\t|\||;/).map((c) => c.trim());
    const caducidad = leerCaducidad(cad ?? '');
    const piezas = Number(pz);
    if (!clave || !lote || !caducidad || !Number.isInteger(piezas) || piezas <= 0) {
      errores.push(`Renglón ${i + 1}: "${linea.trim()}" (revisa clave, lote, caducidad y piezas)`);
      return;
    }
    renglones.push({ clave, lote: lote.toUpperCase(), caducidad, piezas, codigo: null, ubicacion: estante || ESTANTE_PENDIENTE });
  });
  return { renglones, errores };
}

function leerCaducidad(texto: string): string | null {
  let m = texto.match(/^(\d{1,2})\/(\d{2}|\d{4})$/);
  const ultimoDia = (a: number, mes: number) => `${a}-${String(mes).padStart(2, '0')}-${new Date(a, mes, 0).getDate()}`;
  if (m) return +m[1] >= 1 && +m[1] <= 12 ? ultimoDia(m[2].length === 2 ? 2000 + +m[2] : +m[2], +m[1]) : null;
  if ((m = texto.match(/^(\d{4})-(\d{2})$/))) return ultimoDia(+m[1], +m[2]);
  return /^\d{4}-\d{2}-\d{2}$/.test(texto) ? texto : null;
}

// Motivos rápidos; el motivo es opcional.
const MOTIVOS = ['Almacén entregó sin registrar en SICOMED', 'Traspaso de Intelisis', 'Préstamo o donación'];

// Entrada directa a Farmacia: mientras Almacén no use SICOMED, lo que llega a Farmacia se escanea aquí y se suma a
// sus existencias. Igual que el conteo inicial: el código GS1 llena lote y caducidad; si no, se escriben.
@Component({
  selector: 'app-entrada-directa',
  imports: [FormsModule, Topbar, Sidebar, BuscadorMedicamento, CantidadPiezas, EscanerCamara],
  templateUrl: './entrada-directa.html',
  styleUrls: ['../../panel-farmacia/panel-farmacia.css', '../../farmacia-comun.css', './entrada-directa.css'],
})
export class EntradaDirecta {
  protected readonly session = inject(Session);
  protected readonly rolEtiqueta = ROL_ETIQUETA;
  protected readonly items = FARMACIA_MENU;
  protected readonly motivos = MOTIVOS;
  protected readonly fecha = formatoCaducidad;
  private readonly api = inject(FarmaciaApi);
  private readonly notificaciones = inject(Notificaciones);
  private readonly campoCodigo = viewChild<ElementRef<HTMLInputElement>>('campoCodigo');

  codigoEscaneado = '';
  readonly camaraAbierta = signal(false);
  readonly codigo = signal<string | null>(null);
  readonly clave = signal<string | null>(null);
  readonly nombre = signal('');
  readonly codigoNuevo = signal(false);
  lote = '';
  caducidad = '';
  readonly piezas = signal<number | null>(null);
  estante = '';

  readonly lista = signal<Renglon[]>([]);
  readonly totalPiezas = computed(() => this.lista().reduce((t, r) => t + r.piezas, 0));
  motivo = '';
  readonly guardando = signal(false);
  readonly error = signal('');
  readonly recientes = signal<EntradaDirectaRenglon[]>([]);

  constructor() {
    this.cargarRecientes();
    this.cargarExistencias();
  }

  // Existencias de Farmacia: para la lista pegada (lote que ya existe) y para los pendientes de estante.
  readonly existencias = signal<LoteFarmacia[]>([]);
  readonly pendientes = computed(() => this.existencias().filter((l) => l.piezas > 0 && l.ubicacion?.includes(ESTANTE_PENDIENTE)));

  /** Los lotes de la clave que ya hay en Farmacia, para elegir el de la caja en vez de escribirlo otra vez. */
  lotesDeClave(clave: string): LoteFarmacia[] {
    return this.existencias().filter((l) => l.clave === clave);
  }

  /** Un lote de la clave escrito distinto pero con el mismo número ("W26M502" y "W26M502 SAEAC"): puede ser el mismo, o el mismo lote de otro fondo. */
  parecido(clave: string, lote: string): LoteFarmacia | undefined {
    const escrito = lote.trim().toUpperCase();
    const base = loteBase(escrito);
    if (!base) return undefined;
    return this.lotesDeClave(clave).find((l) => l.lote.toUpperCase() !== escrito && loteBase(l.lote) === base);
  }

  // El lote de la caja: uno que ya está en Farmacia (solo se pone la cantidad) o uno nuevo que se escribe.
  readonly loteElegido = signal<LoteFarmacia | null>(null);
  readonly otroLote = signal(false);

  usarLote(l: LoteFarmacia): void {
    this.loteElegido.set(l);
    this.lote = l.lote;
    this.caducidad = l.caducidad;
    if (!this.estante.trim() && l.ubicacion && !l.ubicacion.includes(ESTANTE_PENDIENTE)) this.estante = l.ubicacion;
  }

  cambiarLote(): void {
    this.loteElegido.set(null);
    this.otroLote.set(false);
    this.lote = '';
    this.caducidad = '';
  }

  /** Al saber la clave: si la caja trajo su lote (GS1) y ya existe, se elige solo; si es otro, se deja escrito. */
  private elegirLoteDeLaCaja(clave: string): void {
    this.loteElegido.set(null);
    this.otroLote.set(false);
    if (!this.lote) return;
    const igual = this.lotesDeClave(clave).find((l) => l.lote.toUpperCase() === this.lote.trim().toUpperCase());
    if (igual) this.usarLote(igual);
    else this.otroLote.set(true);
  }

  cargarExistencias(): void {
    this.api.existencias().subscribe({ next: (l) => this.existencias.set(l), error: () => this.existencias.set([]) });
  }

  // ---------- Pegar lista ----------
  textoLista = '';
  readonly erroresLista = signal<string[]>([]);

  /**
   * Pasa lo pegado a la lista de abajo para revisarlo antes de guardar. Si el lote ya está en Farmacia se usa su
   * caducidad (la hoja solo trae mes/año) y se queda en su estante.
   */
  pegarLista(): void {
    const { renglones, errores } = leerLista(this.textoLista);
    const existentes = this.existencias();
    const nuevos: Renglon[] = renglones.map((r) => {
      const ya = existentes.find((l) => l.clave === r.clave && l.lote.toUpperCase() === r.lote);
      const otro = existentes.find((l) => l.clave === r.clave);
      return ya
        ? { ...r, caducidad: ya.caducidad, ubicacion: ya.ubicacion && r.ubicacion === ESTANTE_PENDIENTE ? null : r.ubicacion, nombre: `${ya.medicamento} · lote ya en Farmacia` }
        : { ...r, nombre: otro?.medicamento ?? '' };
    });
    for (const r of renglones) {
      const p = existentes.some((l) => l.clave === r.clave && l.lote.toUpperCase() === r.lote) ? undefined : this.parecido(r.clave, r.lote);
      if (p) errores.push(`${r.clave} lote ${r.lote}: ya hay en Farmacia el lote ${p.lote}. Si es el mismo, quítalo de la lista y pégalo como ${p.lote} para no duplicarlo.`);
    }
    this.lista.update((l) => [...l, ...nuevos]);
    this.erroresLista.set(errores);
    if (nuevos.length) this.textoLista = '';
  }

  // ---------- Pendientes de estante y código ----------
  readonly avisoPendiente = signal('');

  /** Escanea la caja de un lote pendiente: liga el código a la clave y avisa si el código trae otro lote. */
  codigoPendiente(lote: LoteFarmacia, texto: string): void {
    const leido = texto.trim();
    if (!leido) return;
    const gs1 = leerGs1(leido);
    const codigo = gs1?.gtin ?? leido;
    const otroLote = gs1?.lote && gs1.lote.toUpperCase() !== lote.lote.toUpperCase() ? ` Ojo: la caja dice lote ${gs1.lote} y en SICOMED está ${lote.lote}; revisa la hoja.` : '';
    this.api.enlazarCodigo(codigo, lote.clave).subscribe({
      next: () => {
        this.avisoPendiente.set(`✓ Código ${codigo} ligado a ${lote.clave}.${otroLote}`);
        this.cargarExistencias();
      },
      error: (e) => this.avisoPendiente.set(mensajeDeError(e, 'No se pudo guardar el código.')),
    });
  }

  estantePendiente(lote: LoteFarmacia, texto: string): void {
    const estante = texto.trim();
    if (!estante || estante.toUpperCase() === ESTANTE_PENDIENTE) return;
    this.api.cambiarEstante(lote.id, estante).subscribe({
      next: () => {
        this.avisoPendiente.set(`✓ ${lote.clave} lote ${lote.lote} quedó en el estante ${estante.toUpperCase()}.`);
        this.cargarExistencias();
      },
      error: (e) => this.avisoPendiente.set(mensajeDeError(e, 'No se pudo cambiar el estante.')),
    });
  }

  cargarRecientes(): void {
    this.api.entradasDirectas().subscribe({ next: (r) => this.recientes.set(r), error: () => this.recientes.set([]) });
  }

  // Descarga: de quién ('' = todas las personas) y de qué periodo (sin fechas = todas las entradas).
  protected readonly cajasTexto = cajasTexto;
  readonly quienDescarga = signal('');
  descargaDesde = '';
  descargaHasta = '';
  readonly descargando = signal<'pdf' | 'excel' | null>(null);
  readonly avisoDescarga = signal('');
  readonly personas = computed(() => {
    const yo = this.session.usuarioActual()?.nombreCompleto ?? '';
    return [...new Set(this.recientes().map((r) => r.usuario))].filter((n) => n && n !== yo).sort((a, b) => a.localeCompare(b));
  });
  readonly yo = computed(() => this.session.usuarioActual()?.nombreCompleto ?? '');
  // La tabla de recientes muestra lo de la persona elegida para descargar.
  readonly recientesVisibles = computed(() => {
    const quien = this.quienDescarga();
    return quien ? this.recientes().filter((r) => r.usuario === quien) : this.recientes();
  });

  descargar(formato: 'pdf' | 'excel'): void {
    if (this.descargando()) return;
    if (this.descargaDesde && this.descargaHasta && this.descargaDesde > this.descargaHasta) {
      this.avisoDescarga.set('La fecha "Desde" no puede ser después de "Hasta".');
      return;
    }
    this.avisoDescarga.set('');
    this.descargando.set(formato);
    this.api.entradasDirectasPeriodo(this.descargaDesde, this.descargaHasta).subscribe({
      next: async (todas) => {
        try {
          const quien = this.quienDescarga();
          const renglones = quien ? todas.filter((r) => r.usuario === quien) : todas;
          if (!renglones.length) {
            this.avisoDescarga.set('No hay entradas directas con esos datos.');
            return;
          }
          const d = this.descargaDesde, h = this.descargaHasta;
          const periodo = !d && !h ? 'Todas las fechas' : d === h ? this.fecha(d) : !d ? `Hasta el ${this.fecha(h)}` : !h ? `Desde el ${this.fecha(d)}` : `${this.fecha(d)} al ${this.fecha(h)}`;
          const { armarReporteEntradasDirectas } = await import('./reporte-entradas-directas');
          const { cargarLogo } = await import('../../../almacen/despacho/salidas-registradas/comprobante-salidas');
          const doc = armarReporteEntradasDirectas(renglones, quien || 'Todas las personas', periodo, this.yo(), await cargarLogo());
          const persona = quien ? '-' + quien.toLowerCase().normalize('NFD').replace(/[̀-ͯ]/g, '').replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '') : '';
          const archivo = `entradas-directas${persona}-${d || 'inicio'}-a-${h || new Date().toLocaleDateString('en-CA')}`;
          if (formato === 'pdf') {
            doc.save(`${archivo}.pdf`);
          } else {
            const { descargarExcel } = await import('../../../shared/reporte-excel');
            await descargarExcel(doc, archivo);
          }
        } catch {
          this.avisoDescarga.set('No se pudo generar el archivo. Intenta de nuevo.');
        } finally {
          this.descargando.set(null);
        }
      },
      error: (e: HttpErrorResponse) => {
        this.avisoDescarga.set(mensajeDeError(e, 'No se pudieron traer las entradas directas.'));
        this.descargando.set(null);
      },
    });
  }

  escanear(): void {
    let codigo = this.codigoEscaneado.trim();
    if (!codigo) return;
    this.error.set('');
    const gs1 = leerGs1(codigo);
    if (gs1?.gtin) {
      codigo = gs1.gtin;
      if (gs1.lote) this.lote = gs1.lote;
      if (gs1.caducidad) this.caducidad = gs1.caducidad;
    }
    this.codigo.set(codigo);
    this.api.codigoMedicamento(codigo).subscribe({
      next: (m) => {
        this.codigoNuevo.set(false);
        this.clave.set(m.clave);
        this.nombre.set(m.nombre);
        this.elegirLoteDeLaCaja(m.clave);
      },
      error: (e) => {
        this.clave.set(null);
        if (e instanceof HttpErrorResponse && e.status === 404) this.codigoNuevo.set(true);
        else this.error.set(mensajeDeError(e, 'No se pudo consultar el código.'));
      },
    });
  }

  codigoDesdeCamara(codigo: string): void {
    this.camaraAbierta.set(false);
    this.codigoEscaneado = codigo;
    this.escanear();
  }

  /** Código nuevo (o sin código): se elige la clave del catálogo; al guardar el código queda aprendido. */
  elegirClave(m: Medicamento): void {
    this.clave.set(m.clave);
    this.nombre.set(m.descripcionCompleta || m.nombreGenerico);
    this.elegirLoteDeLaCaja(m.clave);
  }

  agregar(): void {
    const clave = this.clave();
    const piezas = this.piezas();
    if (!clave || !this.lote.trim() || !this.caducidad || !piezas || piezas <= 0) {
      this.error.set('Falta la clave, el lote, la caducidad o las piezas.');
      return;
    }
    const igual = this.lotesDeClave(clave).find((l) => l.lote.toUpperCase() === this.lote.trim().toUpperCase());
    if (igual && igual.caducidad !== this.caducidad) {
      this.error.set(`El lote ${igual.lote} ya está en Farmacia con caducidad ${this.fecha(igual.caducidad)}; revisa la caja.`);
      return;
    }
    const p = this.parecido(clave, this.lote);
    if (p && !confirm(`Ya hay en Farmacia el lote ${p.lote} (caduca ${this.fecha(p.caducidad)}, ${p.piezas} piezas).\n\n`
        + `¿${this.lote.trim().toUpperCase()} es OTRO lote, o el mismo pero de otro fondo?\n\nSi es el mismo y del mismo fondo, cancela y toca "Usar ${p.lote}".`)) {
      return;
    }
    this.lista.update((l) => [...l, { clave, nombre: this.nombre(), lote: this.lote.trim().toUpperCase(), caducidad: this.caducidad,
      piezas, codigo: this.codigo(), ubicacion: this.estante.trim() || null }]);
    // El estante se queda para la siguiente caja del mismo anaquel.
    this.codigoEscaneado = '';
    this.codigo.set(null);
    this.clave.set(null);
    this.nombre.set('');
    this.codigoNuevo.set(false);
    this.loteElegido.set(null);
    this.otroLote.set(false);
    this.lote = '';
    this.caducidad = '';
    this.piezas.set(null);
    this.error.set('');
    setTimeout(() => this.campoCodigo()?.nativeElement.focus());
  }

  quitar(i: number): void {
    this.lista.update((l) => l.filter((_, j) => j !== i));
  }

  guardar(): void {
    if (!this.lista().length) return;
    this.guardando.set(true);
    const partidas = this.lista().map(({ nombre: _nombre, ...p }) => p);
    this.api.registrarEntradaDirecta(partidas, this.motivo.trim()).subscribe({
      next: (r) => {
        this.guardando.set(false);
        this.lista.set([]);
        this.motivo = '';
        this.notificaciones.exito('Entrada registrada', `${r.piezas} piezas en ${r.lotes} ${r.lotes === 1 ? 'lote' : 'lotes'}; ya están en Existencias.`);
        this.cargarRecientes();
        this.cargarExistencias();
      },
      error: (e) => {
        this.guardando.set(false);
        this.error.set(mensajeDeError(e, 'No se pudo guardar la entrada.'));
      },
    });
  }
}
