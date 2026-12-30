import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Session } from '../../auth/session';
import { AREAS_ENTREGA, AuditoriaApi, mesActual, periodoTexto } from './auditoria-api';
import { DesgloseEntregas } from './desglose-entregas';
import { veePacientes } from './entradas-salidas';
import { AZUL, DORADO, GRIS, GUINDA, GraficaBarras, Serie } from './grafica-barras';
import { Columna, Fila, TablaReporte } from './tabla-reporte';
import { VistaGraficas } from './vista-graficas';

export interface ConteoRecetas { area: string; completas: number; parciales: number; noSurtidas: number; resurtimiento: number; canceladas: number; total: number }
interface RecetaDetalle { folio: string; fecha: string; area: string; estado: string; resurtida: boolean; paciente: string; expediente: string; medico: string; claves: number; indicadas: number; entregadas: number }

const TIPO: Record<string, [string, string]> = {
  completas: ['SURTIDA', 'surtidas al 100 %'],
  parciales: ['PARCIAL', 'con surtido parcial'],
  noSurtidas: ['NO_DISPENSADA', 'no surtidas'],
  resurtimiento: ['RESURTIMIENTO', 'con resurtimiento'],
  canceladas: ['CANCELADA', 'canceladas'],
  total: ['', 'totales'],
};
const ESTADO: Record<string, string> = { SURTIDA: 'Surtida al 100 %', PARCIAL: 'Surtida parcial', NO_DISPENSADA: 'No surtida', CANCELADA: 'Cancelada' };

/** Con resurtimiento no va: esas recetas ya están al 100 % o parciales y se contarían dos veces. */
export const SERIES_RECETAS: Serie[] = [
  { id: 'completas', titulo: 'Surtida al 100 %', color: AZUL }, { id: 'parciales', titulo: 'Surtida parcial', color: DORADO },
  { id: 'noSurtidas', titulo: 'No surtida', color: GUINDA }, { id: 'canceladas', titulo: 'Cancelada', color: GRIS },
];

// HU64: cuántas recetas se surtieron completas, parciales y con resurtimiento, por área; clic en un total = sus recetas.
@Component({
  selector: 'app-recetas-reporte',
  imports: [FormsModule, DesgloseEntregas, GraficaBarras, TablaReporte, VistaGraficas],
  styleUrls: ['../../almacen/recepcion-almacen/recepcion-comun.css', '../../almacen/despacho/despacho-comun.css', './reportes.css'],
  template: `
    <header class="screen-heading">
      <p class="eyebrow">Auditoría · Solo lectura</p>
      <h1>Recetas surtidas</h1>
      <p><strong>Receta total</strong>: como la dio el médico. <strong>Surtida al 100 %</strong>: se entregó todo.
        <strong>Surtida parcial</strong>: se entregó una parte, porque faltó un medicamento o porque se entrega por periodos.
        <strong>No surtida</strong>: no se entregó nada. @if (pacientes) { En el desglose, da clic en un número para ver sus recetas. }</p>
    </header>

    <nav class="report-filters">
      <button type="button" class="export-button" [class.secondary]="vista() !== 'RECETAS'" [attr.aria-pressed]="vista() === 'RECETAS'" (click)="vista.set('RECETAS')">Cómo se surtieron</button>
      @if (pacientes) { <button type="button" class="export-button" [class.secondary]="vista() !== 'DESGLOSE'" [attr.aria-pressed]="vista() === 'DESGLOSE'" (click)="vista.set('DESGLOSE')">Desglose por paciente, clave, lote o fuente</button> }
    </nav>
    @if (vista() === 'DESGLOSE') {
    <section class="card"><app-desglose-entregas [desdeInicial]="desde()" [hastaInicial]="hasta()" /></section>
    } @else {
    <section class="card">
      <div class="report-filters">
        <label>Desde <input type="date" [ngModel]="desde()" (ngModelChange)="desde.set($event)" /></label>
        <label>hasta <input type="date" [ngModel]="hasta()" (ngModelChange)="hasta.set($event)" /></label>
        <button type="button" class="export-button" (click)="consultar()" [disabled]="cargando()">{{ cargando() ? 'Consultando…' : 'Consultar' }}</button>
      </div>
      @if (error()) { <div class="message error">{{ error() }}</div> }
      <app-vista-graficas>
        <div class="graficas" graficas>
          <app-grafica-barras titulo="Cómo se surtieron las recetas" [filas]="conteo()" [series]="series" etiqueta="area" inicial="dona" />
          <app-grafica-barras titulo="Recetas por servicio" [filas]="conteo()" [series]="series" etiqueta="area" />
          <app-grafica-barras titulo="Por qué no se surtieron" [filas]="noSurtidas()" etiqueta="motivo" [series]="serieCausas" />
          <app-grafica-barras titulo="Por qué quedaron parciales" [filas]="parciales()" etiqueta="motivo" [series]="serieCausas" />
        </div>
      <app-tabla-reporte id="recetas-conteo" titulo="Recetas surtidas por área" [periodo]="periodo()"
        [columnas]="columnasConteo" [filas]="conteo()" (elegirCelda)="abrir($event.fila, $event.columna)" />
        <app-tabla-reporte id="recetas-causas" titulo="Por qué no se surtieron al 100 %" [periodo]="periodo()" [columnas]="columnasCausas"
          [filas]="causas()" vacio="Todas se surtieron al 100 %, o no se anotó el motivo." />
      </app-vista-graficas>
    </section>

    @if (detalleTitulo()) {
      <section class="card">
        <h2>{{ detalleTitulo() }}</h2>
        <app-tabla-reporte id="recetas-detalle" [titulo]="detalleTitulo()" [periodo]="periodo()"
          [columnas]="columnasDetalle" [filas]="detalle()" vacio="Cargando…" />
      </section>
    }
    }
  `,
})
export class RecetasReporte {
  private readonly api = inject(AuditoriaApi);
  readonly pacientes = veePacientes(inject(Session).usuarioActual()?.puesto);
  readonly desde = signal(mesActual().desde);
  readonly hasta = signal(mesActual().hasta);
  readonly vista = signal<'RECETAS' | 'DESGLOSE'>('RECETAS');
  readonly conteo = signal<Fila[]>([]);
  readonly detalle = signal<Fila[]>([]);
  readonly detalleTitulo = signal('');
  readonly cargando = signal(false);
  readonly error = signal('');
  readonly periodo = signal('');

  readonly series = SERIES_RECETAS;
  readonly columnasConteo: Columna[] = [
    { id: 'area', titulo: 'Área' },
    { id: 'total', titulo: 'Receta total', numero: true, clic: this.pacientes },
    { id: 'completas', titulo: 'Surtida al 100 %', numero: true, clic: this.pacientes },
    { id: 'parciales', titulo: 'Surtida parcial', numero: true, clic: this.pacientes },
    { id: 'noSurtidas', titulo: 'No surtida', numero: true, clic: this.pacientes },
    { id: 'resurtimiento', titulo: 'Con resurtimiento', numero: true, clic: this.pacientes },
    { id: 'canceladas', titulo: 'Canceladas', numero: true, clic: this.pacientes },
  ];
  readonly causas = signal<Fila[]>([]);
  readonly noSurtidas = computed(() => this.causas().filter((c) => c['codigo'] === 'NO_DISPENSADA'));
  readonly parciales = computed(() => this.causas().filter((c) => c['codigo'] === 'PARCIAL'));
  readonly serieCausas: Serie[] = [{ id: 'recetas', titulo: 'Recetas' }];
  readonly columnasCausas: Columna[] = [
    { id: 'estado', titulo: 'Cómo quedó' }, { id: 'motivo', titulo: 'Motivo' }, { id: 'recetas', titulo: 'Recetas', numero: true },
  ];
  readonly columnasDetalle: Columna[] = [
    { id: 'fecha', titulo: 'Fecha' }, { id: 'folio', titulo: 'Receta' }, { id: 'area', titulo: 'Área' }, { id: 'estado', titulo: 'Estado' },
    { id: 'paciente', titulo: 'Paciente' }, { id: 'expediente', titulo: 'Expediente' }, { id: 'medico', titulo: 'Médico' },
    { id: 'claves', titulo: 'Claves', numero: true }, { id: 'indicadas', titulo: 'Piezas indicadas', numero: true },
    { id: 'entregadas', titulo: 'Piezas entregadas', numero: true },
  ];

  constructor() {
    this.consultar();
  }

  consultar(): void {
    if (!this.desde() || !this.hasta() || this.desde() > this.hasta()) {
      this.error.set('Elige un periodo válido: la fecha inicial no puede ser después de la final.');
      return;
    }
    this.error.set('');
    this.cargando.set(true);
    this.detalleTitulo.set('');
    this.api.get<{ estado: string; motivo: string; recetas: number }[]>('recetas-causas', { desde: this.desde(), hasta: this.hasta() }).subscribe({
      next: (l) => this.causas.set(l.map((c) => ({ ...c, codigo: c.estado, estado: ESTADO[c.estado] ?? c.estado }))),
      error: () => this.causas.set([]),
    });
    this.api.get<ConteoRecetas[]>('recetas', { desde: this.desde(), hasta: this.hasta() }).subscribe({
      next: (l) => {
        this.conteo.set(l.map((c) => ({ ...c, codigo: c.area, area: AREAS_ENTREGA[c.area] ?? c.area })));
        this.periodo.set(periodoTexto(this.desde(), this.hasta()));
        this.cargando.set(false);
      },
      error: (e) => { this.error.set(e?.error?.mensaje ?? 'No se pudo consultar el reporte.'); this.cargando.set(false); },
    });
  }

  abrir(fila: Fila, columna: string): void {
    const [tipo, texto] = TIPO[columna];
    this.detalleTitulo.set(`Recetas ${texto} · ${fila['area']}`);
    this.detalle.set([]);
    this.api.get<RecetaDetalle[]>('pacientes/recetas', { desde: this.desde(), hasta: this.hasta(), area: String(fila['codigo']), tipo }).subscribe({
      next: (l) => this.detalle.set(l.map((r) => ({
        ...r, resurtida: r.resurtida ? 'Sí' : 'No', area: AREAS_ENTREGA[r.area] ?? r.area,
        estado: (ESTADO[r.estado] ?? r.estado) + (r.resurtida ? ' · resurtida' : ''),
        fecha: new Date(r.fecha).toLocaleString('es-MX', { dateStyle: 'short', timeStyle: 'short' }),
      }))),
      error: (e) => this.error.set(e?.error?.mensaje ?? 'No se pudieron consultar las recetas.'),
    });
  }
}
