import { descargarReporteInventario } from './reporte-inventario';
import { Component, DestroyRef, ElementRef, computed, inject, signal, viewChild } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { DecimalPipe, NgTemplateOutlet } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { ROL_ETIQUETA, Session } from '../../../auth/session';
import { Topbar } from '../../../shared/topbar/topbar';
import { Sidebar } from '../../../shared/sidebar/sidebar';
import { EscanerCamara } from '../../../shared/escaner-camara/escaner-camara';
import { leerGs1 } from '../../../shared/gs1';
import { pitido } from '../../../shared/pitido';
import { Medicamento, leerCaducidad, mensajeDeError } from '../../../almacen/almacen-api';
import { FARMACIA_MENU } from '../../farmacia-nav';
import { ALMACEN_MENU } from '../../../almacen/almacen-nav';
import { BuscadorMedicamento } from '../../buscador-medicamento/buscador-medicamento';
import { AreaConteo, EstadoConteo, FarmaciaApi, LoteIntelisisConteo, NuevoRenglonConteo, RenglonConteo } from '../../farmacia-api';
import { InventarioInicialEstado } from './inventario-inicial-estado';
import { armarCedulaConteo } from './cedula-conteo';
import { avisoMismoLote, llaveLote, piezasPorPoner } from './mismo-lote';

// Cada cuánto se vuelve a pedir el conteo para ver lo que capturan los demás.
const RECARGA_MS = 10_000;

interface Estante {
  // '' = renglones registrados sin estante.
  nombre: string;
  total: number;
  contados: number;
}

type EstadoEstante = 'completo' | 'parcial' | 'sin-contar' | 'vacio';

// Caja escaneada a la que le falta el lote o la caducidad (el código no es GS1 o viene incompleto).
interface CajaPendiente {
  codigo: string;
  loteDelCodigo: boolean;
}

// Inventario inicial (HU25), por estantes, igual para Almacén y Farmacia (el área viene en la
// ruta: data.area). Tablero con el avance de cada estante; al entrar a uno se escanean sus cajas
// (pueden quedar sin contar) y después se capturan las cantidades: cajas en Almacén, piezas en
// Farmacia. Todo vive en el servidor (varias personas a la vez); lo contado se guarda por partes y al final se termina.
@Component({
  selector: 'app-alta-inicial-farmacia',
  imports: [FormsModule, RouterLink, DecimalPipe, NgTemplateOutlet, Topbar, Sidebar, EscanerCamara, BuscadorMedicamento],
  templateUrl: './alta-inicial-farmacia.html',
  styleUrls: ['../../panel-farmacia/panel-farmacia.css', '../../farmacia-comun.css', './alta-inicial-farmacia.css'],
})
export class AltaInicialFarmacia {
  protected readonly session = inject(Session);
  protected readonly rolEtiqueta = ROL_ETIQUETA;
  private readonly api = inject(FarmaciaApi);

  readonly generandoReporte = signal(false);
  /** Reporte "Inventario" del conteo inicial en PDF (con las correcciones hechas después de guardar). */
  async reporteInventario(): Promise<void> {
    this.generandoReporte.set(true);
    try {
      await descargarReporteInventario(this.api, this.area);
    } catch (e) {
      alert(mensajeDeError(e, 'No se pudo generar el reporte de inventario.'));
    } finally {
      this.generandoReporte.set(false);
    }
  }
  private readonly inventario = inject(InventarioInicialEstado);

  readonly area: AreaConteo = inject(ActivatedRoute).snapshot.data['area'] === 'ALMACEN' ? 'almacen' : 'farmacia';
  readonly enAlmacen = this.area === 'almacen';
  readonly items = this.enAlmacen ? ALMACEN_MENU : FARMACIA_MENU;
  readonly unidad = this.enAlmacen ? 'cajas' : 'piezas';
  readonly unidadTitulo = this.enAlmacen ? 'Cajas' : 'Piezas';

  /**
   * En Farmacia se cuentan piezas: "= 2 cajas y 4 sueltas (la caja trae 10)" para que quien pensaba en cajas
   * note el error al instante (1 caja de paracetamol escrita como "1" serían 9 tabletas de menos).
   */
  desglose(renglon: RenglonConteo, texto: string | number | null): string {
    const piezas = Number(texto);
    const porCaja = renglon.piezasPorCaja ?? 1;
    if (this.enAlmacen || porCaja <= 1 || texto === null || texto === '' || !Number.isInteger(piezas) || piezas < 0) return '';
    const cajas = Math.floor(piezas / porCaja);
    return `= ${cajas} ${cajas === 1 ? 'caja' : 'cajas'} y ${piezas % porCaja} sueltas (la caja trae ${porCaja})`;
  }
  readonly nombreArea = this.enAlmacen ? 'Almacén' : 'Farmacia';

  /** Cédula de conteo en Excel con todo lo escaneado, una hoja por estante. */
  async descargarCedula(): Promise<void> {
    const buffer = await armarCedulaConteo(this.renglones(), this.nombreArea.toUpperCase(), new Date().getFullYear());
    const url = URL.createObjectURL(new Blob([buffer], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' }));
    const enlace = document.createElement('a');
    enlace.href = url;
    enlace.download = `Cedula de conteo ${this.nombreArea}.xlsx`;
    enlace.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  }
  readonly rutaExistencias = this.enAlmacen ? '/almacen/recepcion/inventario' : '/farmacia/inventario/existencias';
  readonly destino = this.enAlmacen ? 'el inventario' : 'Existencias';

  readonly estado = signal<EstadoConteo | null>(null);
  readonly errorCarga = signal('');
  readonly mensaje = signal('');
  // El mensaje es un aviso de éxito (guardado por partes), no un error.
  readonly mensajeOk = signal(false);

  // Vista: tablero (null), un estante ('' = sin estante) o revisar y guardar.
  readonly estante = signal<string | null>(null);
  readonly revisando = signal(false);

  // Estantes creados aquí que todavía no tienen cajas (solo en esta pantalla).
  private readonly estantesNuevos = signal<string[]>([]);
  readonly creandoEstante = signal(false);
  nombreNuevo = '';
  private readonly campoEstante = viewChild<ElementRef<HTMLInputElement>>('campoEstante');

  // Escaneo continuo.
  codigoEscaneado = '';
  readonly camaraAbierta = signal(false);
  readonly ultimo = signal<{ texto: string; tipo: 'ok' | 'aviso' | 'error' } | null>(null);
  readonly ultimoId = signal<number | null>(null);
  readonly pendiente = signal<CajaPendiente | null>(null);
  loteManual = '';
  caducidadManual = '';
  // Caja sin lote y caducidad en el código: su clave (sale del código o se elige) y los lotes
  // que Intelisis tiene de esa clave, para tocar uno en vez de escribirlo.
  readonly claveCaja = signal<{ clave: string; nombre: string } | null>(null);
  readonly lotesCaja = signal<LoteIntelisisConteo[] | null>(null);
  readonly buscandoClave = signal(false);
  readonly escribirAMano = signal(false);
  // Caja que ya estaba registrada en el estante: ventana para escribir sus piezas.
  readonly capturando = signal<RenglonConteo | null>(null);
  piezasCaptura = '';
  // Farmacia: se cuenta "cajas completas + piezas sueltas" (ampolletas o tabletas fuera de su caja) y se guarda en piezas.
  cajasCaptura = '';
  sueltasCaptura = '';
  conCajas(renglon: RenglonConteo): boolean {
    return !this.enAlmacen && (renglon.piezasPorCaja ?? 1) > 1;
  }
  totalCaptura(renglon: RenglonConteo): number | null {
    // Los campos numéricos entregan número o null (no texto).
    const textoCajas = String(this.cajasCaptura ?? '').trim();
    const textoSueltas = String(this.sueltasCaptura ?? '').trim();
    if (textoCajas === '' && textoSueltas === '') return null;
    const cajas = textoCajas === '' ? 0 : Number(textoCajas);
    const sueltas = textoSueltas === '' ? 0 : Number(textoSueltas);
    if (![cajas, sueltas].every((n) => Number.isInteger(n) && n >= 0)) return null;
    return cajas * (renglon.piezasPorCaja ?? 1) + sueltas;
  }
  readonly errorCaptura = signal('');
  readonly guardandoCaptura = signal(false);
  private readonly campoPiezas = viewChild<ElementRef<HTMLInputElement>>('campoPiezas');
  // Renglón que se registró en el estante que no era: ventana para pasarlo a otro.
  readonly moviendo = signal<RenglonConteo | null>(null);
  estanteDestino = '';
  readonly errorMover = signal('');
  private readonly campoDestino = viewChild<ElementRef<HTMLInputElement>>('campoDestino');
  // Cambiar el nombre del estante abierto.
  readonly renombrando = signal(false);
  nombreEstanteNuevo = '';
  readonly errorRenombrar = signal('');
  private readonly campoRenombrar = viewChild<ElementRef<HTMLInputElement>>('campoRenombrar');
  // Código nuevo: se elige la clave y se vuelve a mandar la misma caja.
  readonly porClave = signal<NuevoRenglonConteo | null>(null);
  private readonly campoCodigo = viewChild<ElementRef<HTMLInputElement>>('campoCodigo');
  private readonly campoLote = viewChild<ElementRef<HTMLInputElement>>('campoLote');

  // Piezas que se están escribiendo (id → texto); la recarga automática no las pisa.
  readonly borradores = signal<Record<number, string>>({});
  private readonly enviandoCantidad = new Set<number>();
  readonly avisoTabla = signal('');

  readonly confirmando = signal(false);
  readonly guardando = signal(false);

  private readonly hoy = (() => {
    const ahora = new Date();
    return `${ahora.getFullYear()}-${String(ahora.getMonth() + 1).padStart(2, '0')}-${String(ahora.getDate()).padStart(2, '0')}`;
  })();

  readonly renglones = computed(() => this.estado()?.renglones ?? []);

  readonly estantes = computed<Estante[]>(() => {
    const mapa = new Map<string, Estante>();
    for (const nombre of this.estantesNuevos()) mapa.set(nombre, { nombre, total: 0, contados: 0 });
    for (const r of this.renglones()) {
      const nombre = r.ubicacion ?? '';
      const estante = mapa.get(nombre) ?? { nombre, total: 0, contados: 0 };
      estante.total++;
      if (r.cantidad !== null) estante.contados++;
      mapa.set(nombre, estante);
    }
    return [...mapa.values()].sort((a, b) => a.nombre.localeCompare(b.nombre, 'es', { numeric: true }));
  });

  readonly avance = computed(() => {
    const total = this.renglones().length;
    const contados = this.renglones().filter((r) => r.cantidad !== null).length;
    return { total, contados, porcentaje: total ? Math.floor((contados / total) * 100) : 0 };
  });

  // Lo más nuevo arriba.
  readonly renglonesDelEstante = computed(() => {
    const estante = this.estante();
    return this.renglones()
      .filter((r) => (r.ubicacion ?? '') === estante)
      .sort((a, b) => b.id - a.id);
  });

  readonly contadosEstante = computed(() => this.renglonesDelEstante().filter((r) => r.cantidad !== null).length);

  readonly resumen = computed(() => {
    const renglones = this.renglones();
    const llave = (r: RenglonConteo) => `${r.clave}|${r.lote.toUpperCase()}`;
    const porLote = new Map<string, RenglonConteo[]>();
    for (const r of renglones) porLote.set(llave(r), [...(porLote.get(llave(r)) ?? []), r]);
    const repartidos = [...porLote.values()]
      .filter((grupo) => new Set(grupo.map((r) => r.ubicacion ?? '')).size > 1)
      .map((grupo) => ({
        llave: llave(grupo[0]),
        medicamento: grupo[0].medicamento,
        lote: grupo[0].lote,
        partes: grupo.map((r) => `${r.ubicacion ?? 'Sin estante'} (${r.cantidad ?? '?'})`).join(' + '),
        total: grupo.reduce((suma, r) => suma + (r.cantidad ?? 0), 0),
      }));
    const conPiezas = renglones.filter((r) => (r.cantidad ?? 0) > 0 && !r.guardadoEn);
    return {
      renglones: renglones.length,
      claves: new Set(renglones.map((r) => r.clave)).size,
      piezas: renglones.reduce((suma, r) => suma + (r.cantidad ?? 0), 0),
      faltan: renglones.filter((r) => r.cantidad === null && !r.guardadoEn).length,
      porGuardar: renglones.filter((r) => r.cantidad !== null && !r.guardadoEn).length,
      guardados: renglones.filter((r) => r.guardadoEn).length,
      enCero: renglones.filter((r) => r.cantidad === 0).length,
      lotesAlta: new Set(conPiezas.map(llave)).size,
      estantesConFaltantes: this.estantes().filter((e) => e.contados < e.total),
      repartidos,
    };
  });

  // Almacén: cuántas debería haber de cada lote según Intelisis, en piezas; se sugiere al contar.
  private readonly sugeridas = signal<Record<string, number>>({});

  // Renglones de cada clave y lote: el mismo lote puede estar en varios estantes.
  private readonly porLote = computed(() => {
    const mapa = new Map<string, RenglonConteo[]>();
    for (const r of this.renglones()) {
      const lote = llaveLote(r);
      mapa.set(lote, [...(mapa.get(lote) ?? []), r]);
    }
    return mapa;
  });

  /** Aviso cuando el lote también está en otro estante, para no poner dos veces la misma cantidad; null si solo está en este. */
  avisoMismoLote(r: RenglonConteo): { texto: string; conCantidad: boolean } | null {
    if (!this.enAlmacen) return null;
    return avisoMismoLote(r, this.porLote().get(llaveLote(r)) ?? [], this.sugeridas()[llaveLote(r)] ?? null);
  }

  /** Cajas del lote según Intelisis, menos las que ya se pusieron en otros estantes (null si Intelisis no lo tiene). */
  sugerida(r: RenglonConteo): number | null {
    const piezas = this.sugeridaPiezas(r);
    if (piezas === null) return null;
    return Math.round((piezas / (r.piezasPorCaja || 1)) * 10) / 10;
  }

  /** Las mismas, en piezas. */
  sugeridaPiezas(r: RenglonConteo): number | null {
    const total = this.sugeridas()[llaveLote(r)];
    return total === undefined ? null : piezasPorPoner(r, this.porLote().get(llaveLote(r)) ?? [], total);
  }

  usarSugerida(r: RenglonConteo): void {
    const n = this.sugerida(r);
    if (n === null) return;
    this.escribir(r, String(Math.round(n)));
    this.guardarCantidad(r);
  }

  // HU58: folio de inventario de cada estante.
  readonly folios = signal<Record<string, string>>({});
  private cargarFolios(): void {
    this.api.foliosEstante(this.area).subscribe({ next: (f) => this.folios.set(f), error: () => this.folios.set({}) });
  }

  constructor() {
    this.cargarFolios();
    if (this.enAlmacen) this.api.sugeridasConteoAlmacen().subscribe({ next: (s) => this.sugeridas.set(s), error: () => this.sugeridas.set({}) });
    this.cargar();
    const reloj = setInterval(() => {
      if (!document.hidden && !this.guardando() && !this.estado()?.cerrado) { this.cargar(true); this.cargarFolios(); }
    }, RECARGA_MS);
    inject(DestroyRef).onDestroy(() => clearInterval(reloj));
  }

  cargar(silencioso = false): void {
    this.api.conteoInicial(this.area).subscribe({
      next: (estado) => {
        this.estado.set(estado);
        this.errorCarga.set('');
        if (estado.cerrado) this.marcarCerrado();
      },
      error: (error) => {
        if (!silencioso) this.errorCarga.set(mensajeDeError(error, 'No se pudo cargar el inventario inicial.'));
      },
    });
  }

  // ---------- Tablero ----------
  estadoDe(estante: Estante): EstadoEstante {
    if (!estante.total) return 'vacio';
    if (estante.contados === estante.total) return 'completo';
    return estante.contados ? 'parcial' : 'sin-contar';
  }

  textoEstado(estante: Estante): string {
    const estado = this.estadoDe(estante);
    if (estado === 'completo') return '✓ Completo';
    if (estado === 'parcial') return `Faltan ${estante.total - estante.contados}`;
    return estado === 'sin-contar' ? 'Sin contar' : 'Sin códigos';
  }

  nuevoEstante(): void {
    this.nombreNuevo = '';
    this.creandoEstante.set(true);
    setTimeout(() => this.campoEstante()?.nativeElement.focus());
  }

  crearEstante(): void {
    const nombre = this.nombreNuevo.trim().toUpperCase();
    if (!nombre) return;
    if (!this.estantes().some((e) => e.nombre === nombre)) this.estantesNuevos.update((lista) => [...lista, nombre]);
    this.creandoEstante.set(false);
    this.abrir(nombre);
  }

  abrir(nombre: string): void {
    this.estante.set(nombre);
    this.revisando.set(false);
    this.limpiarEscaneo();
    this.avisoTabla.set('');
    this.enfocarEscaner();
  }

  volver(): void {
    this.estante.set(null);
    this.revisando.set(false);
    this.confirmando.set(false);
    this.camaraAbierta.set(false);
    this.limpiarEscaneo();
  }

  revisar(): void {
    this.estante.set(null);
    this.camaraAbierta.set(false);
    this.revisando.set(true);
  }

  // ---------- Registrar cajas ----------
  escanear(): void {
    const texto = this.codigoEscaneado.trim();
    this.codigoEscaneado = '';
    if (!texto) return;
    this.pendiente.set(null);
    this.porClave.set(null);
    const gs1 = leerGs1(texto);
    const codigo = gs1?.gtin ?? texto;
    if (gs1?.lote && gs1.caducidad) {
      this.registrar({ codigo, lote: gs1.lote, caducidad: gs1.caducidad });
      return;
    }
    // Siempre se elige el lote (aunque la clave ya tenga uno en el estante, la caja puede ser de otro lote).
    // Sin lote o sin caducidad en el código: se elige de los lotes de Intelisis de su clave.
    this.loteManual = gs1?.lote ?? '';
    this.caducidadManual = '';
    this.claveCaja.set(null);
    this.lotesCaja.set(null);
    this.escribirAMano.set(false);
    this.pendiente.set({ codigo, loteDelCodigo: !!gs1?.lote });
    // Si el código ya se conoce, la clave sale sola; si no, se elige una vez. Primero en el propio
    // conteo: ahí se guarda el código al registrarlo, y al catálogo pasa hasta guardar el inventario.
    const enConteo = this.renglones().find((r) => r.codigo === codigo);
    if (enConteo) {
      this.usarClaveDeLaCaja(enConteo.clave, enConteo.medicamento);
      return;
    }
    this.buscandoClave.set(true);
    // Lo que escaneó la otra área también sirve: el catálogo o el conteo de Almacén o de Farmacia.
    this.api.claveEnConteo(codigo, this.area).subscribe({
      next: (c) => {
        this.buscandoClave.set(false);
        this.usarClaveDeLaCaja(c.clave, c.nombre);
      },
      error: () => {
        this.buscandoClave.set(false);
        this.avisar('Código nuevo: elige de qué medicamento es la caja.', 'aviso');
      },
    });
  }

  claveElegidaParaCaja(medicamento: Medicamento): void {
    this.usarClaveDeLaCaja(medicamento.clave, medicamento.nombreGenerico);
  }

  private usarClaveDeLaCaja(clave: string, nombre: string): void {
    this.claveCaja.set({ clave, nombre });
    this.lotesCaja.set(null);
    this.api.lotesParaConteo(clave, this.area).subscribe({
      next: (deIntelisis) => {
        // Más los lotes de esa clave que ya se registraron a mano en este conteo (no están en Intelisis).
        const yaVistos = new Set(deIntelisis.map((l) => l.lote.toUpperCase()));
        const aMano = this.renglones()
          .filter((r) => r.clave === clave && !yaVistos.has(r.lote.toUpperCase()))
          .filter((r, i, todos) => todos.findIndex((x) => x.lote.toUpperCase() === r.lote.toUpperCase()) === i)
          .map((r) => ({ lote: r.lote, caducidad: r.caducidad, piezas: null }));
        const lotes = [...deIntelisis, ...aMano];
        this.lotesCaja.set(lotes);
        // Si el código trajo el lote y está en Intelisis, se registra sin preguntar.
        const leido = this.loteManual.trim().toUpperCase();
        const delCodigo = leido ? lotes.filter((l) => l.lote.toUpperCase() === leido || l.lote.toUpperCase().startsWith(leido + ' ')) : [];
        if (delCodigo.length === 1) return this.elegirLote(delCodigo[0]);
        if (!lotes.length) {
          this.escribirAMano.set(true);
          this.avisar(`Intelisis no tiene lotes en existencia de ${clave}: escribe el lote y la caducidad.`, 'aviso');
          setTimeout(() => this.campoLote()?.nativeElement.focus());
          return;
        }
        this.avisar('Toca el lote de la caja.', 'aviso');
      },
      error: (error: HttpErrorResponse) => {
        this.escribirAMano.set(true);
        this.avisar(mensajeDeError(error, 'No se pudieron leer los lotes de Intelisis: escribe el lote y la caducidad.'), 'error');
      },
    });
  }

  elegirLote(lote: LoteIntelisisConteo): void {
    const caja = this.pendiente();
    const clave = this.claveCaja()?.clave;
    if (!caja || !clave) return;
    // Sin caducidad en Intelisis: se pasa a escribirla a mano con el lote ya puesto.
    if (!lote.caducidad) {
      this.loteManual = lote.lote;
      this.aMano();
      return;
    }
    this.registrar({ codigo: caja.codigo, clave, lote: lote.lote, caducidad: lote.caducidad });
  }

  cambiarClaveDeLaCaja(): void {
    this.claveCaja.set(null);
    this.lotesCaja.set(null);
    this.escribirAMano.set(false);
  }

  aMano(): void {
    this.escribirAMano.set(true);
    setTimeout(() => this.campoLote()?.nativeElement.focus());
  }

  codigoDesdeCamara(codigo: string): void {
    this.codigoEscaneado = codigo;
    this.escanear();
  }

  agregarManual(): void {
    const caja = this.pendiente();
    if (!caja) return;
    const lote = this.loteManual.trim();
    if (!lote || !this.caducidadManual.trim()) {
      this.avisar('Falta el lote o la caducidad de la caja.', 'error');
      return;
    }
    const caducidad = leerCaducidad(this.caducidadManual);
    if (!caducidad) {
      this.avisar('No se entiende la caducidad: escríbela como 31/12/2027, o 12/2027 si la caja no trae día.', 'error');
      return;
    }
    this.registrar({ codigo: caja.codigo, clave: this.claveCaja()?.clave, lote, caducidad });
  }

  elegirClave(medicamento: Medicamento): void {
    const caja = this.porClave();
    if (caja) this.registrar({ ...caja, clave: medicamento.clave });
  }

  cancelarCaja(): void {
    this.limpiarEscaneo();
    this.enfocarEscaner();
  }

  private registrar(datos: NuevoRenglonConteo): void {
    const estante = this.estante();
    const nuevo: NuevoRenglonConteo = { ...datos, ubicacion: estante || undefined };
    const yaEstaba = new Set(this.renglones().map((r) => r.id));
    this.api.registrarEnConteo(nuevo, this.area).subscribe({
      next: (renglon) => {
        this.pendiente.set(null);
        this.porClave.set(null);
        this.ponerRenglon(renglon);
        this.ultimoId.set(renglon.id);
        if (yaEstaba.has(renglon.id)) {
          this.abrirCaptura(renglon);
          return;
        } else {
          this.avisar(`✓ ${renglon.medicamento} · lote ${renglon.lote}`, 'ok');
        }
        this.enfocarEscaner();
      },
      error: (error: HttpErrorResponse) => {
        if (error.status === 409) return this.yaGuardado(error);
        if (error.status === 404 && !nuevo.clave) {
          // Código nuevo: se elige la clave y se vuelve a mandar la misma caja.
          this.pendiente.set(null);
          this.porClave.set(nuevo);
          this.avisar(mensajeDeError(error, 'Código nuevo: elige la clave de esta caja.'), 'aviso');
          return;
        }
        this.avisar(mensajeDeError(error, 'No se pudo registrar la caja.'), 'error');
      },
    });
  }

  quitar(renglon: RenglonConteo): void {
    if (renglon.cantidad !== null && !confirm(`¿Quitar ${renglon.medicamento} lote ${renglon.lote}? Ya tiene ${renglon.cantidad} ${this.unidad} contadas.`)) return;
    this.api.quitarDelConteo(renglon.id, this.area).subscribe({
      next: () => this.estado.update((e) => e && { ...e, renglones: e.renglones.filter((r) => r.id !== renglon.id) }),
      error: (error: HttpErrorResponse) => {
        if (error.status === 409) return this.yaGuardado(error);
        this.avisoTabla.set(mensajeDeError(error, 'No se pudo quitar el renglón.'));
      },
    });
  }

  // ---------- Capturar piezas ----------
  valor(renglon: RenglonConteo): string {
    return this.borradores()[renglon.id] ?? (renglon.cantidad === null ? '' : String(renglon.cantidad));
  }

  escribir(renglon: RenglonConteo, texto: string): void {
    this.borradores.update((b) => ({ ...b, [renglon.id]: texto }));
  }

  // Enter guarda y pasa al siguiente renglón, para capturar sin mouse.
  enterCantidad(evento: Event, renglon: RenglonConteo): void {
    evento.preventDefault();
    const campo = evento.target as HTMLInputElement;
    this.guardarCantidad(renglon);
    const campos = [...(campo.closest('tbody')?.querySelectorAll<HTMLInputElement>('input[data-cantidad]') ?? [])];
    const siguiente = campos[campos.indexOf(campo) + 1];
    if (siguiente) {
      siguiente.focus();
      siguiente.select();
    }
  }

  guardarCantidad(renglon: RenglonConteo): void {
    const texto = this.borradores()[renglon.id];
    if (texto === undefined || this.enviandoCantidad.has(renglon.id)) return;
    if (texto.trim() === '') return this.quitarBorrador(renglon.id);
    const cantidad = Number(texto);
    if (!Number.isInteger(cantidad) || cantidad < 0) {
      this.avisoTabla.set(`Escribe las ${this.unidad} con un número entero (0 si no había).`);
      return;
    }
    if (cantidad === renglon.cantidad) return this.quitarBorrador(renglon.id);
    this.avisoTabla.set('');
    this.enviandoCantidad.add(renglon.id);
    this.api.contarRenglon(renglon.id, cantidad, this.area).subscribe({
      next: (actualizado) => {
        this.enviandoCantidad.delete(renglon.id);
        this.ponerRenglon(actualizado);
        // Si mientras tanto escribió otra cosa, se respeta.
        if (this.borradores()[renglon.id] === texto) this.quitarBorrador(renglon.id);
      },
      error: (error: HttpErrorResponse) => {
        this.enviandoCantidad.delete(renglon.id);
        if (error.status === 409) return this.yaGuardado(error);
        this.avisoTabla.set(mensajeDeError(error, `No se guardaron las ${this.unidad} de ${renglon.clave} lote ${renglon.lote}.`));
      },
    });
  }

  // ---------- Ventana de piezas (caja que ya estaba registrada) ----------
  abrirCaptura(renglon: RenglonConteo): void {
    this.limpiarEscaneo();
    this.camaraAbierta.set(false);
    this.ultimoId.set(renglon.id);
    this.piezasCaptura = renglon.cantidad === null ? '' : String(renglon.cantidad);
    const porCaja = renglon.piezasPorCaja ?? 1;
    this.cajasCaptura = renglon.cantidad === null ? '' : String(Math.floor(renglon.cantidad / porCaja));
    this.sueltasCaptura = renglon.cantidad === null ? '' : String(renglon.cantidad % porCaja);
    this.errorCaptura.set('');
    this.capturando.set(renglon);
    setTimeout(() => {
      this.campoPiezas()?.nativeElement.focus();
      this.campoPiezas()?.nativeElement.select();
    });
  }

  cerrarCaptura(): void {
    this.capturando.set(null);
    this.enfocarEscaner();
  }

  guardarCaptura(): void {
    const renglon = this.capturando();
    if (!renglon || this.guardandoCaptura()) return;
    if (this.conCajas(renglon)) {
      const total = this.totalCaptura(renglon);
      this.piezasCaptura = total === null ? '' : String(total);
    }
    const escrito = String(this.piezasCaptura ?? '').trim();
    const cantidad = Number(escrito);
    if (escrito === '' || !Number.isInteger(cantidad) || cantidad < 0) {
      this.errorCaptura.set(`Escribe las ${this.unidad} con un número entero (0 si no había).`);
      return;
    }
    this.guardandoCaptura.set(true);
    this.api.contarRenglon(renglon.id, cantidad, this.area).subscribe({
      next: (actualizado) => {
        this.guardandoCaptura.set(false);
        this.ponerRenglon(actualizado);
        this.capturando.set(null);
        this.avisar(`✓ ${actualizado.medicamento} · lote ${actualizado.lote}: ${cantidad} ${this.unidad}`, 'ok');
        this.enfocarEscaner();
      },
      error: (error: HttpErrorResponse) => {
        this.guardandoCaptura.set(false);
        if (error.status === 409) {
          this.capturando.set(null);
          return this.yaGuardado(error);
        }
        this.errorCaptura.set(mensajeDeError(error, `No se guardaron las ${this.unidad}.`));
      },
    });
  }

  // ---------- Cambiar el nombre del estante ----------
  abrirRenombrar(): void {
    this.nombreEstanteNuevo = this.estante() ?? '';
    this.errorRenombrar.set('');
    this.renombrando.set(true);
    setTimeout(() => this.campoRenombrar()?.nativeElement.select());
  }

  cerrarRenombrar(): void {
    this.renombrando.set(false);
    this.enfocarEscaner();
  }

  renombrar(): void {
    const actual = this.estante();
    if (actual === null) return;
    const nuevo = this.nombreEstanteNuevo.trim();
    if (!nuevo) {
      this.errorRenombrar.set('Escribe el nombre del estante.');
      return;
    }
    if (nuevo === actual) return this.cerrarRenombrar();
    const yaExiste = this.estantes().some((e) => e.nombre === nuevo);
    // Estante recién creado y todavía sin cajas: solo vive en esta pantalla.
    if (!this.renglonesDelEstante().length) {
      this.estantesNuevos.update((lista) => lista.filter((n) => n !== actual).concat(yaExiste ? [] : [nuevo]));
      this.estante.set(nuevo);
      return this.cerrarRenombrar();
    }
    this.api.renombrarEstante(actual, nuevo, this.area).subscribe({
      next: (estado) => {
        this.estado.set(estado);
        this.estantesNuevos.update((lista) => lista.filter((n) => n !== actual && n !== nuevo));
        this.estante.set(nuevo);
        this.renombrando.set(false);
        this.avisar(yaExiste ? `Se juntó con el estante ${nuevo}; los lotes repetidos sumaron sus ${this.unidad}.` : `El estante ahora se llama ${nuevo}.`, 'ok');
        this.enfocarEscaner();
      },
      error: (error: HttpErrorResponse) => {
        if (error.status === 409) {
          this.renombrando.set(false);
          return this.yaGuardado(error);
        }
        this.errorRenombrar.set(mensajeDeError(error, 'No se pudo cambiar el nombre del estante.'));
      },
    });
  }

  // ---------- Mover a otro estante ----------
  // ---------- Corregir un renglón (verificación antes de guardar) ----------
  readonly corrigiendo = signal<RenglonConteo | null>(null);
  readonly errorCorregir = signal('');
  readonly guardandoCorreccion = signal(false);
  claveCorregir = '';
  loteCorregir = '';
  caducidadCorregir = '';

  abrirCorregir(renglon: RenglonConteo): void {
    this.claveCorregir = renglon.clave;
    this.loteCorregir = renglon.lote;
    this.caducidadCorregir = renglon.caducidad;
    this.errorCorregir.set('');
    this.corrigiendo.set(renglon);
  }

  guardarCorreccion(): void {
    const r = this.corrigiendo();
    if (!r || this.guardandoCorreccion()) return;
    this.guardandoCorreccion.set(true);
    this.api.corregirRenglonConteo(r.id, { clave: this.claveCorregir.trim(), lote: this.loteCorregir.trim(), caducidad: this.caducidadCorregir || null }, this.area)
      .subscribe({
        next: (actualizado) => {
          this.guardandoCorreccion.set(false);
          this.corrigiendo.set(null);
          this.ponerRenglon(actualizado);
        },
        error: (error: HttpErrorResponse) => {
          this.guardandoCorreccion.set(false);
          if (error.status === 409) return this.yaGuardado(error);
          this.errorCorregir.set(mensajeDeError(error, 'No se pudo corregir el renglón.'));
        },
      });
  }

  abrirMover(renglon: RenglonConteo): void {
    this.estanteDestino = '';
    this.errorMover.set('');
    this.moviendo.set(renglon);
    setTimeout(() => this.campoDestino()?.nativeElement.focus());
  }

  cerrarMover(): void {
    this.moviendo.set(null);
  }

  mover(): void {
    const renglon = this.moviendo();
    if (!renglon) return;
    const destino = this.estanteDestino.trim();
    if (destino === (renglon.ubicacion ?? '')) {
      this.errorMover.set('Ya está en ese estante; escribe otro.');
      return;
    }
    this.api.moverEnConteo(renglon.id, destino, this.area).subscribe({
      next: (resultado) => {
        // Si en el destino ya estaba el lote, el backend juntó los dos y borró este.
        this.estado.update((e) => e && { ...e, renglones: e.renglones.filter((r) => r.id !== renglon.id) });
        this.ponerRenglon(resultado);
        this.moviendo.set(null);
        const juntado = resultado.id !== renglon.id ? ` (ya estaba ahí: se juntaron y se sumaron las ${this.unidad})` : '';
        this.avisoTabla.set('');
        this.avisar(`${renglon.medicamento} · lote ${renglon.lote} pasó a ${destino || 'Sin estante'}${juntado}.`, 'ok');
      },
      error: (error: HttpErrorResponse) => {
        if (error.status === 409) {
          this.moviendo.set(null);
          return this.yaGuardado(error);
        }
        this.errorMover.set(mensajeDeError(error, 'No se pudo mover el renglón.'));
      },
    });
  }

  // ---------- Guardar ----------
  guardar(): void {
    if (this.guardando()) return;
    this.guardando.set(true);
    this.mensaje.set('');
    this.api.guardarInventarioInicial(this.area).subscribe({
      next: (estado) => {
        this.guardando.set(false);
        this.confirmando.set(false);
        this.estado.set(estado);
        this.marcarCerrado();
      },
      error: (error: HttpErrorResponse) => {
        this.guardando.set(false);
        this.confirmando.set(false);
        if (error.status === 409) return this.yaGuardado(error);
        // Todo o nada: no se guardó nada; se corrige y se vuelve a intentar.
        this.mensaje.set(mensajeDeError(error, 'No se pudo guardar el inventario inicial. No se guardó nada.'));
      },
    });
  }

  // Farmacia: lo ya contado pasa a Existencias y se sigue escaneando lo que falta.
  guardarContado(): void {
    const n = this.resumen().porGuardar;
    if (this.guardando() || !n) return;
    if (!confirm(`¿Pasar a ${this.destino} los ${n} renglones ya contados? Después ya no se pueden corregir aquí; el conteo sigue abierto para lo que falta.`)) return;
    this.guardando.set(true);
    this.mensaje.set('');
    this.mensajeOk.set(false);
    this.api.guardarContado(this.area).subscribe({
      next: (estado) => {
        this.guardando.set(false);
        this.estado.set(estado);
        this.mensaje.set(`Listo: ${n} renglones ya están en ${this.destino}. Pueden seguir escaneando.`);
        this.mensajeOk.set(true);
      },
      error: (error: HttpErrorResponse) => {
        this.guardando.set(false);
        if (error.status === 409) return this.yaGuardado(error);
        this.mensaje.set(mensajeDeError(error, 'No se pudo guardar lo contado. No se guardó nada.'));
      },
    });
  }

  // Renglón ya guardado que se contó mal: se escribe lo que de verdad se contó; lo surtido y dado de baja después se respeta.
  corregirGuardado(r: RenglonConteo): void {
    const texto = prompt(`${r.medicamento} · lote ${r.lote} (estante ${r.ubicacion ?? '—'})\nSe contaron ${r.cantidad ?? 0} ${this.unidad}. ¿Cuántas eran de verdad?`, String(r.cantidad ?? 0));
    if (texto === null) return;
    const cantidad = Number(texto);
    if (!Number.isInteger(cantidad) || cantidad < 0) return this.mensaje.set(`Escribe un número entero de ${this.unidad}.`);
    const motivo = prompt('¿Por qué se corrige? (queda registrado)');
    if (!motivo?.trim()) return;
    this.api.corregirConteoGuardado(r.id, cantidad, motivo.trim(), this.area).subscribe({
      next: (lote) => {
        this.mensajeOk.set(true);
        this.mensaje.set(this.enAlmacen
          ? `Listo: el conteo de ${r.clave} lote ${r.lote} quedó en ${cantidad} cajas; al estante solo se le sumó o restó la diferencia.`
          : `Listo: el conteo de ${r.clave} lote ${r.lote} quedó en ${cantidad} y la existencia del lote en ${(lote as { piezas: number }).piezas} piezas.`);
        this.cargar(true);
      },
      error: (e) => {
        this.mensajeOk.set(false);
        this.mensaje.set(mensajeDeError(e, 'No se pudo corregir el conteo.'));
      },
    });
  }

  // ---------- Formato ----------
  // AAAA-MM-DD → DD/MM/AAAA.
  fechaCorta(fecha: string): string {
    return `${fecha.slice(8, 10)}/${fecha.slice(5, 7)}/${fecha.slice(0, 4)}`;
  }

  fechaHora(valor: string | null): string {
    return valor ? new Date(valor).toLocaleString('es-MX', { dateStyle: 'long', timeStyle: 'short' }) : '';
  }

  esVencido(renglon: RenglonConteo): boolean {
    return renglon.caducidad < this.hoy;
  }

  numero(valor: number): string {
    return valor.toLocaleString('es-MX');
  }

  // ---------- Apoyo ----------
  private ponerRenglon(renglon: RenglonConteo): void {
    this.estado.update(
      (e) =>
        e && {
          ...e,
          renglones: e.renglones.some((r) => r.id === renglon.id)
            ? e.renglones.map((r) => (r.id === renglon.id ? renglon : r))
            : [...e.renglones, renglon],
        },
    );
  }

  private quitarBorrador(id: number): void {
    this.borradores.update(({ [id]: _, ...resto }) => resto);
  }

  // Otra persona ya guardó el inventario inicial: se muestra el aviso y la pantalla de cerrado.
  private yaGuardado(error: HttpErrorResponse): void {
    this.mensaje.set(mensajeDeError(error, `El inventario inicial de ${this.nombreArea} ya se guardó.`));
    this.marcarCerrado();
    this.cargar();
  }

  private avisar(texto: string, tipo: 'ok' | 'aviso' | 'error'): void {
    this.ultimo.set({ texto, tipo });
    pitido(tipo === 'ok' ? 'ok' : 'error');
  }

  private limpiarEscaneo(): void {
    this.codigoEscaneado = '';
    this.pendiente.set(null);
    this.porClave.set(null);
    this.claveCaja.set(null);
    this.lotesCaja.set(null);
    this.escribirAMano.set(false);
    this.ultimo.set(null);
  }

  private enfocarEscaner(): void {
    setTimeout(() => this.campoCodigo()?.nativeElement.focus());
  }

  // Solo Farmacia quita la opción de su menú; Almacén la deja (la pantalla avisa que ya se guardó).
  private marcarCerrado(): void {
    if (!this.enAlmacen) this.inventario.marcarCerrado();
  }
}
