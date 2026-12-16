import { ActivatedRoute } from '@angular/router';
import { Component, computed, inject, signal } from '@angular/core';
import { Location } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ROL_ETIQUETA, Session } from '../../../auth/session';
import { Topbar } from '../../../shared/topbar/topbar';
import { Sidebar } from '../../../shared/sidebar/sidebar';
import { leerGs1 } from '../../../shared/gs1';
import { mensajeDeError } from '../../../almacen/almacen-api';
import { FARMACIA_MENU } from '../../farmacia-nav';
import { forkJoin } from 'rxjs';
import { EntregaEncontrada as EntregaApi, FarmaciaApi, PartidaEntregada as PartidaApi } from '../../farmacia-api';
import { MarcaSeguridad } from '../../../shared/marca-seguridad/marca-seguridad';

// Partida de una entrega que se puede devolver (HU34).
interface PartidaEntregada {
  partidaId: number;
  // Entrega a la que pertenece (el carrito guarda una entrega por medicamento; aquí se ven juntas).
  entregaId: number;
  clave: string;
  medicamento: string;
  lote: string;
  entregada: number;
  // Lo que se captura en esta devolución.
  devolver: number;
  danado: boolean;
  // Cómo se comprobó que la caja que regresa es de este lote (escaneada o revisada a mano).
  verificacion: 'ESCANEO' | 'MANUAL' | null;
}

// Lote sin el sufijo de origen de Intelisis ("6020174 SCC" → "6020174"), en mayúsculas.
function loteBase(lote: string): string {
  return lote.trim().toUpperCase().split(/[ /]/)[0];
}

// Entrega encontrada por folio, expediente o lote.
interface EntregaEncontrada {
  id: number;
  folio: string;
  receta: string;
  expediente: string | null;
  paciente: string;
  fecha: string;
  despachador: string;
  partidas: PartidaEntregada[];
}

import { DevolucionAgrupada, agruparDevoluciones, comoSeComprobo, fechaHora } from './agrupar-devoluciones';

function hoyIso(): string {
  return new Date().toLocaleDateString('en-CA');
}

// Farmacia · Devoluciones (HU34). La entrega se busca por su folio, el de la receta, el
// expediente o el lote; lo devuelto en buen estado regresa al mismo lote y lo dañado queda
// como merma (HU35).
import { abrirHojaBaja } from '../../hojas-baja/abrir-hoja-baja';

type PartidaConEntrega = PartidaApi & { entregaId?: number };

// Junta las entregas de la misma receta y día en una (folios "E-000032, E-000033"); cada partida recuerda su entrega.
export function juntarPorReceta(lista: EntregaApi[]): EntregaApi[] {
  const grupos = new Map<string, EntregaApi>();
  for (const e of lista) {
    const llave = `${e.receta}|${e.fecha.slice(0, 10)}`;
    const partidas = e.partidas.map((p) => ({ ...p, entregaId: e.id }));
    const ya = grupos.get(llave);
    grupos.set(llave, ya ? { ...ya, folio: `${ya.folio}, ${e.folio}`, partidas: [...ya.partidas, ...partidas] } : { ...e, partidas });
  }
  return [...grupos.values()];
}

@Component({
  selector: 'app-devoluciones',
  imports: [MarcaSeguridad, FormsModule, Topbar, Sidebar],
  templateUrl: './devoluciones.html',
  styleUrls: ['../../panel-farmacia/panel-farmacia.css', '../../farmacia-comun.css'],
  styles: [
    '.check { display: flex; align-items: center; gap: 6px; font-size: 12px; }',
    '.motivos { display: flex; flex-wrap: wrap; gap: 6px; margin: 6px 0; }',
    '.btn.chico { padding: 6px 12px; font-size: 13px; }',
    '.motivos .activo { border-color: var(--color-guinda); background: var(--color-guinda-suave); color: var(--color-guinda); }',
    '.etiqueta-campo { font-weight: 600; font-size: 14px; } .etiqueta-campo small { font-weight: 400; color: #777; }',
    '.filtro-dev { display: grid; gap: 6px; margin-bottom: 10px; }',
    '.selector-dia { display: flex; align-items: stretch; gap: 6px; height: 38px; }',
    '.selector-dia .flecha { width: 38px; border: 1px solid var(--color-border); border-radius: 8px; background: #fff; color: var(--color-guinda); font-size: 20px; line-height: 1; cursor: pointer; }',
    '.selector-dia .flecha:disabled, .selector-dia .ir-hoy:disabled { opacity: .35; cursor: default; }',
    '.dia-actual { position: relative; flex: 1; display: flex; align-items: center; justify-content: center; gap: 8px; padding: 0 12px; border: 1px solid var(--color-guinda); border-radius: 8px; background: var(--color-guinda-suave); color: var(--color-guinda); font-weight: 700; font-size: 14px; cursor: pointer; }',
    '.dia-texto::first-letter { text-transform: uppercase; }',
    '.dia-actual input { position: absolute; inset: 0; width: 100%; height: 100%; opacity: 0; cursor: pointer; border: 0; padding: 0; }',
    '.dia-actual input::-webkit-calendar-picker-indicator { position: absolute; inset: 0; width: 100%; height: 100%; cursor: pointer; }',
    '.selector-dia .ir-hoy { padding: 0 12px; border: 1px solid var(--color-border); border-radius: 8px; background: #fff; color: var(--color-guinda); font-weight: 600; cursor: pointer; }',
    '.selector-periodo { display: grid; grid-template-columns: 1fr 1fr; gap: 6px 10px; }',
    '.selector-periodo label { display: grid; gap: 2px; font-size: 11px; font-weight: 700; color: var(--color-text-muted); text-transform: uppercase; }',
    '.selector-periodo input { height: 36px; padding: 0 8px; border: 1px solid var(--color-border); border-radius: 8px; font: inherit; font-size: 13px; }',
    '.selector-periodo .atajos { grid-column: 1 / -1; display: flex; gap: 14px; }',
    '.dev-datos { display: grid; grid-template-columns: max-content 1fr; gap: 4px 12px; margin-top: 8px; font-size: 13px; }',
    '.dev-datos span { color: var(--color-text-muted); } .dev-datos b { font-weight: 600; overflow-wrap: anywhere; }',
    '.descarga-dev { gap: 6px; align-items: center; } .descarga-dev small { margin-right: auto; color: #666; }',
    '.dev-item { padding: 0; min-width: 0; } .dev-item.abierta { outline: 2px solid var(--color-guinda-suave); }',
    '.dev-tabla { table-layout: fixed; } .dev-tabla th, .dev-tabla td { white-space: normal; overflow-wrap: anywhere; padding: 6px 4px; vertical-align: top; }',
    '.dev-tabla th:nth-child(1) { width: 40%; } .dev-tabla th:nth-child(2) { width: 30%; } .dev-tabla th:nth-child(3) { width: 10%; } .dev-tabla th:nth-child(4) { width: 20%; }',
    '.dev-cabeza { all: unset; box-sizing: border-box; display: grid; gap: 2px; width: 100%; padding: 12px 16px; cursor: pointer; }',
    '.dev-cabeza:hover { background: rgba(97, 18, 50, 0.04); } .dev-cabeza:focus-visible { outline: 2px solid var(--color-guinda); }',
    '.dev-detalle { display: grid; gap: 8px; padding: 4px 16px 14px; border-top: 1px dashed #ddd; }',
    '.dev-tabla { width: 100%; font-size: 12px; } .dev-tabla th { font-size: 11px; }',
    '.dev-detalle .btn { justify-self: start; }',
  ],
})
export class Devoluciones {
  protected readonly session = inject(Session);
  protected readonly rolEtiqueta = ROL_ETIQUETA;
  readonly items = FARMACIA_MENU;

  readonly busqueda = signal('');
  readonly aviso = signal('');
  readonly entrega = signal<EntregaEncontrada | null>(null);
  // Lista de la derecha: las devoluciones de un día (hoy al entrar) o de un periodo.
  readonly modoLista = signal<'dia' | 'periodo'>('dia');
  readonly diaLista = signal(hoyIso());
  readonly desdeLista = signal(hoyIso());
  readonly hastaLista = signal(hoyIso());
  readonly devolucionesLista = signal<DevolucionAgrupada[]>([]);
  readonly cargandoLista = signal(false);
  readonly avisoLista = signal('');
  // La devolución abierta (con su detalle a la vista).
  readonly abierta = signal<string | null>(null);
  readonly descargando = signal<'pdf' | 'excel' | null>(null);
  readonly hoy = hoyIso();
  protected readonly fechaHora = fechaHora;
  protected readonly comoSeComprobo = comoSeComprobo;
  readonly tituloLista = computed(() => {
    if (this.modoLista() === 'periodo') {
      const d = this.desdeLista(), h = this.hastaLista();
      return d === h ? `Devoluciones del ${fechaHora(d)}` : `Devoluciones del ${fechaHora(d)} al ${fechaHora(h)}`;
    }
    return this.diaLista() === this.hoy ? 'Devoluciones de hoy' : `Devoluciones del ${fechaHora(this.diaLista())}`;
  });
  readonly totalPiezasLista = computed(() => this.devolucionesLista().reduce((t, g) => t + g.piezas, 0));
  readonly motivo = signal('');
  // Motivos más comunes; ninguno es obligatorio.
  readonly motivosRapidos = [
    'Error de captura', 'Cambio de tratamiento', 'Alta del paciente', 'Suspensión médica',
    'Defunción', 'Paciente no lo necesitó', 'Sobró del tratamiento', 'Caja dañada',
  ];
  readonly otro = signal(false);
  elegirOtro(): void {
    this.otro.set(!this.otro());
    this.motivo.set('');
  }
  // Por qué se devuelve: un error de captura deja lo devuelto pendiente; una receta cancelada la cierra.
  readonly cancelarReceta = signal(false);
  private readonly api = inject(FarmaciaApi);
  // Si la búsqueda trae varias entregas (por ejemplo, por expediente), se elige una.
  readonly encontradas = signal<EntregaApi[]>([]);
  readonly buscando = signal(false);
  readonly guardando = signal(false);
  readonly error = signal('');
  // Caja que regresa: se escanea para comprobar su lote.
  readonly codigoCaja = signal('');
  readonly avisoCaja = signal('');
  // Si la entrega se buscó escaneando la caja, ese lote ya queda comprobado al elegirla.
  private loteBuscado: string | null = null;

  constructor() {
    this.cargarDelDia();
    // Desde Hospitalización o el historial de hojas de baja: llega con la receta o el folio de la entrega ya buscado.
    const buscar = inject(ActivatedRoute).snapshot.queryParamMap.get('buscar');
    this.vieneDeOtraPantalla = !!buscar;
    if (buscar) {
      this.busqueda.set(buscar);
      this.buscar();
    }
  }

  private cargarDelDia(): void {
    if (this.modoLista() === 'periodo' && this.desdeLista() > this.hastaLista()) {
      this.avisoLista.set('La fecha "Desde" no puede ser después de "Hasta".');
      return;
    }
    this.avisoLista.set('');
    this.cargandoLista.set(true);
    const pedido = this.modoLista() === 'periodo'
      ? this.api.devolucionesPeriodo(this.desdeLista(), this.hastaLista())
      : this.api.devolucionesDelDia(this.diaLista());
    pedido.subscribe({
      next: (lista) => {
        this.cargandoLista.set(false);
        this.devolucionesLista.set(agruparDevoluciones(lista));
      },
      error: (error) => {
        this.cargandoLista.set(false);
        this.avisoLista.set(mensajeDeError(error, 'No se pudieron cargar las devoluciones.'));
      },
    });
  }

  // ---- Lista de devoluciones (derecha) ----
  cambiarModoLista(modo: 'dia' | 'periodo'): void {
    this.modoLista.set(modo);
    this.abierta.set(null);
    this.cargarDelDia();
  }

  cambiarDia(valor: string): void {
    if (!valor) return;
    this.diaLista.set(valor);
    this.abierta.set(null);
    this.cargarDelDia();
  }

  // Un día antes o después del que se ve (sin pasar de hoy).
  moverDia(dias: number): void {
    const [a, m, d] = this.diaLista().split('-').map(Number);
    const nuevo = new Date(a, m - 1, d + dias).toLocaleDateString('en-CA');
    if (nuevo > this.hoy) return;
    this.cambiarDia(nuevo);
  }

  // "lunes 15 dic 2026"
  nombreDia(iso: string): string {
    const [a, m, d] = iso.split('-').map(Number);
    return new Date(a, m - 1, d).toLocaleDateString('es-MX', { weekday: 'long', day: 'numeric', month: 'short', year: 'numeric' }).replace(/\./g, '');
  }

  // dias > 0: los últimos N días (con hoy); 0: del día 1 del mes a hoy.
  atajoPeriodo(dias: number): void {
    const ahora = new Date();
    const desde = dias > 0
      ? new Date(ahora.getFullYear(), ahora.getMonth(), ahora.getDate() - (dias - 1))
      : new Date(ahora.getFullYear(), ahora.getMonth(), 1);
    this.cambiarPeriodo(desde.toLocaleDateString('en-CA'), this.hoy);
  }

  cambiarPeriodo(desde: string, hasta: string): void {
    if (!desde || !hasta) return;
    this.desdeLista.set(desde);
    this.hastaLista.set(hasta);
    this.abierta.set(null);
    this.cargarDelDia();
  }

  abrirOCerrar(g: DevolucionAgrupada): void {
    this.abierta.set(this.abierta() === g.llave ? null : g.llave);
  }

  private yo(): string {
    return this.session.usuarioActual()?.nombreCompleto ?? '';
  }

  // Comprobante en PDF de una sola devolución.
  async pdfDevolucion(g: DevolucionAgrupada): Promise<void> {
    try {
      const { armarComprobanteDevolucion } = await import('./reporte-devoluciones');
      const { cargarLogo } = await import('../../../almacen/despacho/salidas-registradas/comprobante-salidas');
      const doc = armarComprobanteDevolucion(g, this.yo(), await cargarLogo());
      doc.save(`devolucion-${g.folioEntrega.replace(/[^A-Za-z0-9-]+/g, '-')}-${g.fecha.slice(0, 10)}.pdf`);
    } catch {
      this.avisoLista.set('No se pudo generar el PDF. Intenta de nuevo.');
    }
  }

  // Todo lo que se ve en la lista, en PDF o Excel.
  async descargarLista(formato: 'pdf' | 'excel'): Promise<void> {
    if (this.descargando()) return;
    const grupos = this.devolucionesLista();
    if (!grupos.length) {
      this.avisoLista.set('No hay devoluciones que descargar en estas fechas.');
      return;
    }
    this.descargando.set(formato);
    try {
      const periodo = this.tituloLista().replace(/^Devoluciones (de |del )?/, '').replace(/^hoy$/, fechaHora(this.hoy));
      const { armarReporteDevoluciones } = await import('./reporte-devoluciones');
      const { cargarLogo } = await import('../../../almacen/despacho/salidas-registradas/comprobante-salidas');
      const doc = armarReporteDevoluciones(grupos, periodo, this.yo(), await cargarLogo());
      const archivo = this.modoLista() === 'periodo'
        ? `devoluciones-${this.desdeLista()}-a-${this.hastaLista()}`
        : `devoluciones-${this.diaLista()}`;
      if (formato === 'pdf') {
        doc.save(`${archivo}.pdf`);
      } else {
        const { descargarExcel } = await import('../../../shared/reporte-excel');
        await descargarExcel(doc, archivo);
      }
    } catch {
      this.avisoLista.set('No se pudo generar el archivo. Intenta de nuevo.');
    } finally {
      this.descargando.set(null);
    }
  }

  readonly partidas = computed(() =>
    (this.entrega()?.partidas ?? []).map((partida) => ({ ...partida, excede: partida.devolver > partida.entregada })),
  );

  readonly faltantes = computed(() => {
    const faltan: string[] = [];
    const partidas = this.partidas();
    if (!partidas.some((partida) => partida.devolver > 0)) faltan.push('las piezas que se devuelven');
    if (partidas.some((partida) => partida.excede)) faltan.push('corregir las partidas con más piezas de las entregadas');
    const sinComprobar = partidas.filter((p) => p.devolver > 0 && !p.verificacion).map((p) => p.lote);
    if (sinComprobar.length) faltan.push(`escanear la caja o revisar el lote impreso de: ${sinComprobar.join(', ')}`);
    return faltan;
  });

  buscar(): void {
    const texto = this.busqueda().trim();
    if (!texto) {
      this.aviso.set('Escribe el folio de la entrega, el expediente o escanea la caja devuelta.');
      return;
    }
    const gs1 = leerGs1(texto);
    if (gs1?.lote) this.busqueda.set(gs1.lote);
    this.loteBuscado = gs1?.lote ?? null;
    // HU34 CA1: por folio de la entrega, folio de la receta, expediente o lote.
    this.buscando.set(true);
    this.ultimaLista = [];
    this.entrega.set(null);
    this.encontradas.set([]);
    this.aviso.set('');
    this.api.buscarEntregas(this.busqueda().trim()).subscribe({
      next: (lista) => {
        this.buscando.set(false);
        // Las entregas de la misma receta y día (el carrito guarda una por medicamento) se ven como una sola.
        lista = juntarPorReceta(lista);
        if (lista.length === 1) this.elegirEntrega(lista[0]);
        else if (lista.length > 1) {
          this.ultimaLista = lista;
          this.encontradas.set(lista);
          this.aviso.set(`${lista.length} entregas coinciden; elige la que se devuelve.`);
        } else this.sinEntregas(this.busqueda().trim());
      },
      error: (error) => {
        this.buscando.set(false);
        this.aviso.set(mensajeDeError(error, 'No se pudo buscar la entrega.'));
      },
    });
  }

  // Solo se devuelve lo que Farmacia entregó en SICOMED. Si el folio es de una receta de Intelisis
  // que aún no se entrega aquí, se explica en lugar de solo decir que no hay resultados.
  private sinEntregas(texto: string): void {
    const general = `No hay entregas en Farmacia con "${texto}". Busca por el folio de la entrega (E-000123), el folio de la receta, el expediente o el lote.`;
    if (!/^\d{4,9}$/.test(texto)) {
      this.aviso.set(general);
      return;
    }
    this.api.recetaDeIntelisis(texto).subscribe({
      next: (receta) =>
        this.aviso.set(
          `La receta ${receta.folio ?? texto} sí existe en Intelisis, pero todavía no se ha entregado en Farmacia, así que no hay nada que devolver. ` +
            'Primero se registra su entrega en Ventanilla › Entrega con receta.',
        ),
      error: () => this.aviso.set(general),
    });
  }

  // Reimprimir la hoja de baja (todas las entregas de esa receta en el día juntas, ya con lo devuelto restado).
  imprimirHojaBaja(entrega: EntregaApi): void {
    const ids = [...new Set(entrega.partidas.map((p) => (p as PartidaConEntrega).entregaId ?? entrega.id))];
    abrirHojaBaja({ id: entrega.id, entregas: ids.length ? ids : [entrega.id] });
  }

  fechaCorta(valor: string): string {
    return new Date(valor).toLocaleString('es-MX', { dateStyle: 'short', timeStyle: 'short' });
  }

  // Llegó desde Hospitalización u Hojas de baja (con ?buscar=): "← Regresar" vuelve a esa pantalla.
  readonly vieneDeOtraPantalla: boolean;
  private readonly location = inject(Location);
  volverAtras(): void {
    this.location.back();
  }

  // Para "← Regresar": la lista de la última búsqueda (si trajo varias entregas).
  private ultimaLista: EntregaApi[] = [];

  /** Deja la entrega elegida sin registrar nada: vuelve a la lista de la búsqueda o al buscador. */
  regresar(): void {
    this.entrega.set(null);
    this.encontradas.set(this.ultimaLista);
    this.aviso.set(this.ultimaLista.length ? `${this.ultimaLista.length} entregas coinciden; elige la que se devuelve.` : '');
    this.motivo.set('');
    this.otro.set(false);
    this.cancelarReceta.set(false);
    this.codigoCaja.set('');
    this.avisoCaja.set('');
    this.error.set('');
  }

  elegirEntrega(entrega: EntregaApi): void {
    this.encontradas.set([]);
    this.aviso.set('');
    this.motivo.set('');
    this.otro.set(false);
    this.cancelarReceta.set(false);
    this.entrega.set({
      id: entrega.id,
      folio: entrega.folio,
      receta: entrega.receta,
      expediente: entrega.expediente,
      paciente: entrega.paciente,
      fecha: new Date(entrega.fecha).toLocaleString('es-MX', { dateStyle: 'short', timeStyle: 'short' }),
      despachador: entrega.despachador,
      // Solo lo que todavía se puede devolver de cada lote (lo ya devuelto o sacado del carrito no sale).
      partidas: entrega.partidas.filter((p) => p.entregada - p.devuelta > 0).map((p) => ({
        partidaId: p.partidaId,
        entregaId: (p as PartidaConEntrega).entregaId ?? entrega.id,
        clave: p.clave,
        medicamento: p.medicamento,
        lote: p.lote,
        entregada: p.entregada - p.devuelta,
        devolver: 0,
        danado: false,
        verificacion: this.loteBuscado && loteBase(p.lote) === loteBase(this.loteBuscado) ? 'ESCANEO' : null,
      })),
    });
    this.codigoCaja.set('');
    this.avisoCaja.set('');
  }

  // Escanea la caja que regresa: si su código trae el lote, se comprueba contra los lotes de la entrega.
  escanearCaja(): void {
    const entrega = this.entrega();
    const codigo = this.codigoCaja().trim();
    if (!entrega || !codigo) return;
    this.codigoCaja.set('');
    const lote = leerGs1(codigo)?.lote;
    if (!lote) {
      this.avisoCaja.set('El código de esta caja no trae el lote: revisa el lote impreso en la caja y marca la casilla de su renglón.');
      return;
    }
    const renglon = entrega.partidas.find((p) => loteBase(p.lote) === loteBase(lote));
    if (!renglon) {
      this.avisoCaja.set(`El lote ${lote} no es de la entrega ${entrega.folio}: esa caja no se puede devolver aquí.`);
      return;
    }
    this.cambiarPartida(entrega.partidas.indexOf(renglon), { verificacion: 'ESCANEO' });
    this.avisoCaja.set(`✓ Lote ${renglon.lote} comprobado. Escribe cuántas piezas regresan.`);
  }

  // Sin lote en el código: el despachador confirma que revisó el lote impreso en la caja.
  revisarAMano(indice: number, revisado: boolean): void {
    this.cambiarPartida(indice, { verificacion: revisado ? 'MANUAL' : null });
  }

  registrar(): void {
    const entrega = this.entrega();
    if (!entrega || this.faltantes().length || this.guardando()) return;
    this.guardando.set(true);
    this.error.set('');
    // Una devolución por entrega (las partidas pueden venir de varias entregas de la misma receta).
    const porEntrega = new Map<number, { partidaId: number; piezas: number; danado: boolean; verificacion: 'ESCANEO' | 'MANUAL' }[]>();
    for (const p of entrega.partidas.filter((x) => x.devolver > 0)) {
      porEntrega.set(p.entregaId, [...(porEntrega.get(p.entregaId) ?? []),
        { partidaId: p.partidaId, piezas: p.devolver, danado: p.danado, verificacion: p.verificacion! }]);
    }
    forkJoin([...porEntrega].map(([id, partidas]) => this.api.registrarDevolucion(id, this.motivo().trim(), partidas, this.cancelarReceta()))).subscribe({
      next: (porCada) => {
        const registradas = porCada.flat();
        this.guardando.set(false);
        const piezas = registradas.reduce((total, d) => total + d.piezas, 0);
        const posterior = registradas.some((d) => d.enResumen === 'DEVOLUCION');
        this.aviso.set(
          `Devolución de ${piezas} piezas registrada en la entrega ${entrega.folio}.` +
            (posterior ? ' Ese día ya se había dado de baja: aparece como "Devolucion Farmacia" en el resumen de hoy.' : ''),
        );
        this.entrega.set(null);
        this.busqueda.set('');
        this.cargarDelDia();
      },
      error: (error) => {
        this.guardando.set(false);
        this.error.set(mensajeDeError(error, 'No se pudo registrar la devolución.'));
      },
    });
  }

  cambiarPartida(indice: number, cambios: Partial<PartidaEntregada>): void {
    this.entrega.update((actual) =>
      actual ? { ...actual, partidas: actual.partidas.map((partida, i) => (i === indice ? { ...partida, ...cambios } : partida)) } : actual,
    );
  }
}
