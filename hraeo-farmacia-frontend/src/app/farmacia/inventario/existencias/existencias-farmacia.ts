import { descargarExcelInventario, descargarReporteInventario } from '../alta-inicial/reporte-inventario';
import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ROL_ETIQUETA, Session } from '../../../auth/session';
import { Topbar } from '../../../shared/topbar/topbar';
import { Sidebar } from '../../../shared/sidebar/sidebar';
import { leerGs1 } from '../../../shared/gs1';
import { mensajeDeError } from '../../../almacen/almacen-api';
import { FARMACIA_MENU } from '../../farmacia-nav';
import { menuSupervision } from '../../../supervision/supervision-nav';
import { Baja, FarmaciaApi, LoteFarmacia, MOTIVO_BAJA_TEXTO, MotivoBajaManual } from '../../farmacia-api';
import { abrirHojaStock, pestanaParaImprimir } from '../../hojas-baja/abrir-hoja-baja';
import { MarcaSeguridad } from '../../../shared/marca-seguridad/marca-seguridad';
import { descargarCsv, hoyIso } from '../../../shared/csv';
import { CajasQuirofano, PiezasEnCaja } from '../../cajas-quirofano/cajas-quirofano';
import { Paginacion, Paginador } from '../../../shared/paginador/paginador';
import { diaLocal } from '../../../shared/fechas';

// Meses hacia adelante para considerar un lote "próximo a caducar", igual que en Almacén.
const MESES_ALERTA_CADUCIDAD = 9;

type Filtro = '' | 'FEFO' | 'POR_CADUCAR' | 'VENCIDO';

// Farmacia · Existencias (HU27). El inventario de Farmacia se llena con el alta inicial (HU25)
// y la recepción (HU26); el backend calcula el lote que sale primero, los por caducar y los vencidos.
import { coincideClave } from '../../../shared/buscar';
@Component({
  selector: 'app-existencias-farmacia',
  imports: [MarcaSeguridad, FormsModule, Topbar, Sidebar, Paginador],
  templateUrl: './existencias-farmacia.html',
  styleUrls: ['../../panel-farmacia/panel-farmacia.css', '../../farmacia-comun.css', './existencias-farmacia.css'],
})
export class ExistenciasFarmacia {
  // Por páginas: el inventario de Farmacia puede tener cientos de lotes.
  readonly pagLotes = new Paginacion(() => this.lotesFiltrados());

  protected readonly session = inject(Session);
  protected readonly rolEtiqueta = ROL_ETIQUETA;
  // HU57: Supervisión la consulta desde su menú, sin acciones.
  readonly items = this.session.usuarioActual()?.rol === 'SUPERVISION' ? menuSupervision(this.session.usuarioActual()?.puesto) : FARMACIA_MENU;
  readonly mesesAlerta = MESES_ALERTA_CADUCIDAD;

  readonly lotes = signal<LoteFarmacia[]>([]);
  readonly busqueda = signal('');
  readonly filtro = signal<Filtro>('');
  readonly avisoBusqueda = signal('');
  readonly cargando = signal(true);
  readonly error = signal('');

  // Lotes en orden de clave y caducidad, con el estado que calcula el backend.
  readonly lotesConEstado = computed(() =>
    [...this.lotes()].sort((a, b) => a.clave.localeCompare(b.clave) || a.caducidad.localeCompare(b.caducidad)),
  );

  /** Reporte para Supervisión: en Farmacia no debería caducar nada, porque todo es para pacientes. */
  descargarProximosACaducar(): void {
    const hoy = Date.now();
    const dias = (caducidad: string) => Math.ceil((new Date(caducidad).getTime() - hoy) / 86400000);
    const filas: (string | number)[][] = this.lotesConEstado()
      .filter((l) => l.piezas > 0 && (l.porCaducar || l.estado === 'VENCIDO'))
      .map((l) => [
        l.clave, l.medicamento, l.lote, l.caducidad, dias(l.caducidad),
        l.piezas, l.estado === 'VENCIDO' ? 'Vencido' : l.estado === 'FEFO' ? 'Sale primero' : 'En espera', 'Estante',
      ]);
    // También lo que está dentro de las cajas de quirófano.
    for (const l of this.enCajas().filter((c) => this.porCaducar(c.caducidad) || this.vencido(c.caducidad))) {
      filas.push([l.clave, l.medicamento, l.lote, l.caducidad, dias(l.caducidad), l.piezas, this.vencido(l.caducidad) ? 'Vencido' : 'Por caducar', l.cajas.join(' · ')]);
    }
    filas.sort((a, b) => String(a[3]).localeCompare(String(b[3])));
    descargarCsv(
      `farmacia-proximos-a-caducar-${hoyIso()}.csv`,
      `Farmacia · próximos a caducar (${MESES_ALERTA_CADUCIDAD} meses) y vencidos · ${hoyIso()}`,
      ['Clave', 'Medicamento', 'Lote', 'Caducidad', 'Días para caducar', 'Piezas', 'Estado', 'Dónde está'],
      filas,
    );
  }

  // ---------- Lo que está dentro de las cajas de quirófano ----------
  readonly enCajas = signal<PiezasEnCaja[]>([]);
  readonly piezasEnCajas = computed(() => this.enCajas().reduce((t, l) => t + l.piezas, 0));
  readonly enCajasPorCaducar = computed(() => this.enCajas().filter((l) => this.porCaducar(l.caducidad) || this.vencido(l.caducidad)).length);
  private readonly hoy = hoyIso();
  private readonly limiteCaducidad = (() => {
    const fecha = new Date();
    fecha.setMonth(fecha.getMonth() + MESES_ALERTA_CADUCIDAD);
    return diaLocal(fecha);
  })();

  vencido(caducidad: string): boolean {
    return caducidad < this.hoy;
  }

  porCaducar(caducidad: string): boolean {
    return caducidad >= this.hoy && caducidad <= this.limiteCaducidad;
  }

  private readonly api = inject(FarmaciaApi);

  readonly generandoReporte = signal(false);
  /** Reporte "Inventario" del conteo inicial en PDF (con las correcciones hechas después de guardar). */
  async reporteInventario(formato: 'pdf' | 'excel' = 'pdf'): Promise<void> {
    this.generandoReporte.set(true);
    try {
      if (formato === 'excel') await descargarExcelInventario(this.api, 'farmacia');
      else await descargarReporteInventario(this.api, 'farmacia');
    } catch (e) {
      alert(mensajeDeError(e, 'No se pudo generar el reporte de inventario.'));
    } finally {
      this.generandoReporte.set(false);
    }
  }

  // HU58: folio de inventario de cada estante.
  readonly folios = signal<Record<string, string>>({});

  constructor() {
    this.api.foliosEstante('farmacia').subscribe({ next: (f) => this.folios.set(f), error: () => this.folios.set({}) });
    this.api.puedoCorregirLotes().subscribe({ next: (si) => this.puedeCorregir.set(si), error: () => this.puedeCorregir.set(false) });
    inject(CajasQuirofano).enCajas().subscribe({ next: (lista) => this.enCajas.set(lista), error: () => this.enCajas.set([]) });
    this.cargarExistencias();
  }

  private cargarExistencias(): void {
    this.api.existencias().subscribe({
      next: (lotes) => {
        this.lotes.set(lotes);
        this.cargando.set(false);
      },
      error: (error) => {
        this.error.set(mensajeDeError(error, 'No se pudo cargar el inventario de Farmacia.'));
        this.cargando.set(false);
      },
    });
  }

  // ---------- Corregir lote (todo Farmacia, queda a su nombre): número, caducidad y piezas, con motivo ----------
  readonly puedeCorregir = signal(false);
  readonly corrigiendo = signal<number | null>(null);
  corrLote = '';
  corrCaducidad = '';
  corrPiezas: number | null = null;
  corrMotivo = '';
  empezarCorreccion(lote: LoteFarmacia): void {
    this.corrigiendo.set(lote.id);
    this.corrLote = lote.lote;
    this.corrCaducidad = lote.caducidad.slice(0, 10);
    this.corrPiezas = lote.piezas;
    this.corrMotivo = '';
  }
  guardarCorreccion(lote: LoteFarmacia): void {
    if (!this.corrMotivo.trim() || !this.corrLote.trim() || !this.corrCaducidad || this.corrPiezas == null || this.corrPiezas < 0) {
      return this.avisoCodigo.set({ tipo: 'error', texto: 'Completa lote, caducidad, piezas y el motivo de la corrección.' });
    }
    this.api.corregirLote(lote.id, { lote: this.corrLote.trim(), caducidad: this.corrCaducidad, piezas: Number(this.corrPiezas), motivo: this.corrMotivo.trim() })
      .subscribe({
        next: () => {
          this.corrigiendo.set(null);
          this.avisoCodigo.set({ tipo: 'ok', texto: `Se corrigió ${lote.clave} lote ${this.corrLote.trim()}. Queda registrado quién, cuándo y por qué.` });
          this.cargarExistencias();
        },
        error: (error) => this.avisoCodigo.set({ tipo: 'error', texto: mensajeDeError(error, 'No se pudo corregir el lote.') }),
      });
  }

  // ---------- Baja de varias claves: elegir lotes → piezas, motivo y porqué → verificar → finalizar → acta ----------
  readonly varias = signal<{ lote: LoteFarmacia; piezas: number | null }[]>([]);
  readonly variasPaso = signal<'CAPTURA' | 'VERIFICAR' | 'LISTA'>('CAPTURA');
  readonly variasMotivo = signal<MotivoBajaManual>('DANO');
  readonly variasDetalle = signal('');
  readonly variasFecha = signal(new Date().toLocaleDateString('en-CA'));
  readonly variasHechas = signal<Baja[]>([]);
  enVarias(lote: LoteFarmacia): boolean {
    return this.varias().some((v) => v.lote.id === lote.id);
  }
  alternarVarias(lote: LoteFarmacia): void {
    this.variasPaso.set('CAPTURA');
    this.varias.update((l) => (l.some((v) => v.lote.id === lote.id) ? l.filter((v) => v.lote.id !== lote.id) : [...l, { lote, piezas: null }]));
  }
  piezasVarias(id: number, piezas: number | null): void {
    this.varias.update((l) => l.map((v) => (v.lote.id === id ? { ...v, piezas } : v)));
  }
  readonly faltaVarias = computed(() => {
    const mal = this.varias().find((v) => !Number.isInteger(Number(v.piezas)) || Number(v.piezas) <= 0 || Number(v.piezas) > v.lote.piezas);
    if (mal) return `Revisa las piezas de ${mal.lote.clave} lote ${mal.lote.lote} (de 1 a ${mal.lote.piezas}).`;
    if (!this.variasDetalle().trim()) return this.variasMotivo() === 'STOCK_AREA' ? 'Escribe a qué área se le da el stock.' : 'Escribe por qué se dan de baja.';
    return '';
  });
  finalizarVarias(): void {
    if (this.faltaVarias() || this.guardandoBaja()) return;
    this.guardandoBaja.set(true);
    // La baja por stock saca su hoja, como los surtidos; la pestaña se abre en el clic para que no la bloquee el navegador.
    const pestana = this.variasMotivo() === 'STOCK_AREA' ? pestanaParaImprimir() : null;
    this.api
      .registrarBajas(this.varias().map((v) => ({ loteId: v.lote.id, piezas: Number(v.piezas) })), this.variasMotivo(), this.variasDetalle().trim(), this.variasFecha())
      .subscribe({
        next: (bajas) => {
          this.guardandoBaja.set(false);
          this.variasHechas.set(bajas);
          this.variasPaso.set('LISTA');
          this.varias.set([]);
          this.variasDetalle.set('');
          if (bajas[0]?.motivo === 'STOCK_AREA') abrirHojaStock(bajas, pestana);
          this.cargarExistencias();
        },
        error: (error) => {
          pestana?.close();
          this.guardandoBaja.set(false);
          this.avisoCodigo.set({ tipo: 'error', texto: mensajeDeError(error, 'No se dio de baja nada.') });
        },
      });
  }
  async imprimirActaVarias(): Promise<void> {
    const { armarReporteBajas } = await import('../bajas/reporte-bajas');
    const { cargarLogo } = await import('../../../almacen/despacho/salidas-registradas/comprobante-salidas');
    const bajas = this.variasHechas();
    const dia = bajas[0]?.fecha.slice(0, 10).split('-').reverse().join('/') ?? '';
    armarReporteBajas(bajas, 'Acta de baja', dia, this.session.usuarioActual()?.nombreCompleto ?? '', await cargarLogo())
      .save(`acta-de-baja-${bajas[0]?.fecha.slice(0, 10) ?? ''}.pdf`);
  }

  // ---------- Baja por daño, extravío o stock de un área (lo caducado se da de baja solo, a las 00:00) ----------
  readonly puedeDarDeBaja = computed(() => this.session.usuarioActual()?.rol === 'FARMACIA');
  protected readonly motivoBajaTexto = MOTIVO_BAJA_TEXTO;
  readonly dandoDeBaja = signal<number | null>(null);
  readonly bajaPiezas = signal<number | null>(null);
  readonly bajaMotivo = signal<MotivoBajaManual>('DANO');
  readonly bajaDetalle = signal('');
  // Día en que pasó; de inicio hoy, se puede poner un día anterior si se captura tarde.
  readonly hoyIso = new Date().toLocaleDateString('en-CA');
  // Las bajas se pueden capturar con fecha desde el 1 de enero del año.
  readonly inicioAnio = `${new Date().getFullYear()}-01-01`;
  readonly bajaFecha = signal(this.hoyIso);
  readonly guardandoBaja = signal(false);

  empezarBaja(lote: LoteFarmacia): void {
    this.dandoDeBaja.set(lote.id);
    this.bajaPiezas.set(null);
    this.bajaMotivo.set('DANO');
    this.bajaDetalle.set('');
    this.bajaFecha.set(this.hoyIso);
  }

  faltaParaBaja(lote: LoteFarmacia): string {
    const piezas = Number(this.bajaPiezas());
    if (!Number.isInteger(piezas) || piezas <= 0) return 'Escribe cuántas piezas se dan de baja.';
    if (piezas > lote.piezas) return `No pueden ser más de las ${lote.piezas} piezas del lote.`;
    if (!this.bajaDetalle().trim()) {
      return this.bajaMotivo() === 'STOCK_AREA' ? 'Escribe a qué área se le da el stock.' : 'Describe qué pasó (ej. frasco roto, caja mojada).';
    }
    return '';
  }

  guardarBaja(lote: LoteFarmacia): void {
    if (this.faltaParaBaja(lote) || this.guardandoBaja()) return;
    const piezas = Number(this.bajaPiezas());
    this.guardandoBaja.set(true);
    const pestana = this.bajaMotivo() === 'STOCK_AREA' ? pestanaParaImprimir() : null;
    this.api.registrarBaja(lote.id, piezas, this.bajaMotivo(), this.bajaDetalle().trim(), this.bajaFecha()).subscribe({
      next: (baja) => {
        this.guardandoBaja.set(false);
        this.dandoDeBaja.set(null);
        if (baja.motivo === 'STOCK_AREA') abrirHojaStock([baja], pestana);
        this.avisoCodigo.set({ tipo: 'ok', texto: `Se dieron de baja ${baja.piezas} piezas de ${lote.clave} lote ${lote.lote} · ${MOTIVO_BAJA_TEXTO[baja.motivo]}${baja.motivo === 'STOCK_AREA' ? `: ${baja.detalle}` : ''}. Aparece en Caducados y mermas.` });
        this.cargarExistencias();
      },
      error: (error) => {
        pestana?.close();
        this.guardandoBaja.set(false);
        this.avisoCodigo.set({ tipo: 'error', texto: mensajeDeError(error, 'No se pudo registrar la baja.') });
      },
    });
  }

  // ---------- Enlazar el código de la caja a una clave que se dio de alta sin código ----------
  // Cambiar un lote de estante (queda quién, cuándo y de dónde a dónde).
  readonly cambiandoEstante = signal<number | null>(null);
  readonly estanteNuevo = signal('');
  readonly estantes = computed(() => [...new Set(this.lotes().map((l) => l.ubicacion).filter((u): u is string => !!u))].sort());

  empezarCambioEstante(lote: LoteFarmacia): void {
    this.estanteNuevo.set(lote.ubicacion ?? '');
    this.cambiandoEstante.set(lote.id);
  }

  guardarEstante(lote: LoteFarmacia): void {
    const nuevo = this.estanteNuevo().trim();
    if (!nuevo) return;
    this.api.cambiarEstante(lote.id, nuevo).subscribe({
      next: (actualizado) => {
        this.lotes.update((lista) => lista.map((l) => (l.id === lote.id ? { ...l, ubicacion: actualizado.ubicacion } : l)));
        this.cambiandoEstante.set(null);
        this.avisoCodigo.set({ tipo: 'ok', texto: `${lote.clave} lote ${lote.lote} quedó en el estante ${actualizado.ubicacion}.` });
      },
      error: (error) => this.avisoCodigo.set({ tipo: 'error', texto: mensajeDeError(error, 'No se pudo cambiar el estante.') }),
    });
  }

  readonly claveEnlazando = signal<string | null>(null);
  readonly avisoCodigo = signal<{ tipo: 'ok' | 'error'; texto: string } | null>(null);
  codigoNuevo = '';

  empezarEnlace(clave: string): void {
    this.claveEnlazando.set(clave);
    this.codigoNuevo = '';
    this.avisoCodigo.set(null);
    setTimeout(() => document.getElementById('codigo-nuevo')?.focus());
  }

  enlazarCodigo(): void {
    const clave = this.claveEnlazando();
    const crudo = this.codigoNuevo.trim();
    if (!clave || !crudo) return;
    const gs1 = leerGs1(crudo);
    const codigo = gs1?.gtin ?? crudo;
    this.api.enlazarCodigo(codigo, clave).subscribe({
      next: () => {
        this.claveEnlazando.set(null);
        this.avisoCodigo.set({ tipo: 'ok', texto: `Código ${codigo} enlazado a ${clave}. Ya se puede escanear para surtir.` });
        this.cargarExistencias();
      },
      error: (e) => this.avisoCodigo.set({ tipo: 'error', texto: mensajeDeError(e, 'No se pudo guardar el código.') }),
    });
  }

  // Los vencidos se muestran pero no cuentan como disponibles (HU27 CA3).
  readonly totales = computed(() => {
    const lista = this.lotesConEstado();
    const disponibles = lista.filter((lote) => lote.estado !== 'VENCIDO');
    return {
      piezas: disponibles.reduce((total, lote) => total + lote.piezas, 0),
      lotes: disponibles.length,
      claves: new Set(disponibles.map((lote) => lote.clave)).size,
      porCaducar: lista.filter((lote) => lote.porCaducar).length,
      vencidos: lista.filter((lote) => lote.estado === 'VENCIDO').length,
    };
  });

  readonly filtros = computed(() => {
    const lista = this.lotesConEstado();
    return [
      { valor: '' as Filtro, etiqueta: 'Todos', total: lista.length },
      { valor: 'FEFO' as Filtro, etiqueta: 'Salen primero', total: lista.filter((lote) => lote.estado === 'FEFO').length },
      { valor: 'POR_CADUCAR' as Filtro, etiqueta: 'Por caducar', total: lista.filter((lote) => lote.porCaducar).length },
      { valor: 'VENCIDO' as Filtro, etiqueta: 'Vencidos', total: lista.filter((lote) => lote.estado === 'VENCIDO').length },
    ];
  });

  readonly lotesFiltrados = computed(() => {
    const texto = this.busqueda().trim().toLowerCase();
    return this.lotesConEstado().filter((lote) => {
      if (this.filtro() === 'FEFO' && lote.estado !== 'FEFO') return false;
      if (this.filtro() === 'POR_CADUCAR' && !lote.porCaducar) return false;
      if (this.filtro() === 'VENCIDO' && lote.estado !== 'VENCIDO') return false;
      if (!texto) return true;
      return `${lote.clave} ${lote.medicamento} ${lote.lote} ${lote.ubicacion ?? ''} ${(lote.codigos ?? []).join(' ')}`.toLowerCase().includes(texto)
        || coincideClave(lote.clave, texto);
    });
  });

  // Con la pistola o el teclado: si el código es GS1 se busca por su lote; si solo trae el
  // producto (GTIN o código normal), se busca por el código de barras ligado a la clave.
  buscarEscaneado(): void {
    const gs1 = leerGs1(this.busqueda());
    if (gs1?.lote) {
      this.busqueda.set(gs1.lote);
      this.avisoBusqueda.set(`Código GS1 leído: se busca el lote ${gs1.lote}.`);
    } else if (gs1?.gtin) {
      this.busqueda.set(gs1.gtin);
      this.avisoBusqueda.set(`Código GS1 leído: se busca el código de barras ${gs1.gtin}.`);
    } else {
      this.avisoBusqueda.set('');
    }
  }

  fecha(valor: string): string {
    const [anio, mes, dia] = valor.split('-');
    return `${dia}/${mes}/${anio}`;
  }

  numero(valor: number): string {
    return valor.toLocaleString('es-MX');
  }
}
