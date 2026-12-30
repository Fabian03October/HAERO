import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Session } from '../../auth/session';
import { AREAS_ENTREGA, AuditoriaApi, mesActual, periodoTexto } from './auditoria-api';
import { veePacientes } from './entradas-salidas';
import { AZUL, DORADO, GUINDA, GraficaBarras, Serie } from './grafica-barras';
import { Columna, Fila, TablaReporte } from './tabla-reporte';

export interface ConteoRecetas { area: string; completas: number; parciales: number; resurtimiento: number; canceladas: number; total: number }
interface RecetaDetalle { folio: string; fecha: string; area: string; estado: string; resurtida: boolean; paciente: string; expediente: string; medico: string; claves: number; indicadas: number; entregadas: number }

const TIPO: Record<string, [string, string]> = {
  completas: ['SURTIDA', 'surtidas completas'],
  parciales: ['PARCIAL', 'parciales'],
  resurtimiento: ['RESURTIMIENTO', 'con resurtimiento'],
  canceladas: ['CANCELADA', 'canceladas'],
  total: ['', 'todas'],
};
const ESTADO: Record<string, string> = { SURTIDA: 'Completa', PARCIAL: 'Parcial', CANCELADA: 'Cancelada' };

/** Con resurtimiento no va: esas recetas ya están en completas o parciales y se contarían dos veces. */
export const SERIES_RECETAS: Serie[] = [
  { id: 'completas', titulo: 'Completas', color: AZUL }, { id: 'parciales', titulo: 'Parciales', color: DORADO }, { id: 'canceladas', titulo: 'Canceladas', color: GUINDA },
];

// HU64: cuántas recetas se surtieron completas, parciales y con resurtimiento, por área; clic en un total = sus recetas.
@Component({
  selector: 'app-recetas-reporte',
  imports: [FormsModule, GraficaBarras, TablaReporte],
  styleUrls: ['../../almacen/recepcion-almacen/recepcion-comun.css', '../../almacen/despacho/despacho-comun.css', './reportes.css'],
  template: `
    <header class="screen-heading">
      <p class="eyebrow">Auditoría · Solo lectura</p>
      <h1>Recetas surtidas</h1>
      <p>Recetas del periodo por área: surtidas completas, parciales y con resurtimiento (una receta resurtida también
        cuenta como completa o parcial). @if (pacientes) { Da clic en un total para ver sus recetas. }</p>
    </header>

    <section class="card">
      <div class="report-filters">
        <label>Desde <input type="date" [ngModel]="desde()" (ngModelChange)="desde.set($event)" /></label>
        <label>hasta <input type="date" [ngModel]="hasta()" (ngModelChange)="hasta.set($event)" /></label>
        <button type="button" class="export-button" (click)="consultar()" [disabled]="cargando()">{{ cargando() ? 'Consultando…' : 'Consultar' }}</button>
      </div>
      @if (error()) { <div class="message error">{{ error() }}</div> }
      <app-grafica-barras titulo="Recetas por área" [filas]="conteo()" [series]="series" etiqueta="area" />
      <app-tabla-reporte id="recetas-conteo" titulo="Recetas surtidas por área" [periodo]="periodo()"
        [columnas]="columnasConteo" [filas]="conteo()" (elegirCelda)="abrir($event.fila, $event.columna)" />
    </section>

    @if (detalleTitulo()) {
      <section class="card">
        <h2>{{ detalleTitulo() }}</h2>
        <app-tabla-reporte id="recetas-detalle" [titulo]="detalleTitulo()" [periodo]="periodo()"
          [columnas]="columnasDetalle" [filas]="detalle()" vacio="Cargando…" />
      </section>
    }
  `,
})
export class RecetasReporte {
  private readonly api = inject(AuditoriaApi);
  readonly pacientes = veePacientes(inject(Session).usuarioActual()?.puesto);
  readonly desde = signal(mesActual().desde);
  readonly hasta = signal(mesActual().hasta);
  readonly conteo = signal<Fila[]>([]);
  readonly detalle = signal<Fila[]>([]);
  readonly detalleTitulo = signal('');
  readonly cargando = signal(false);
  readonly error = signal('');
  readonly periodo = signal('');

  readonly series = SERIES_RECETAS;
  readonly columnasConteo: Columna[] = [
    { id: 'area', titulo: 'Área' },
    { id: 'completas', titulo: 'Completas', numero: true, clic: this.pacientes },
    { id: 'parciales', titulo: 'Parciales', numero: true, clic: this.pacientes },
    { id: 'resurtimiento', titulo: 'Con resurtimiento', numero: true, clic: this.pacientes },
    { id: 'canceladas', titulo: 'Canceladas', numero: true, clic: this.pacientes },
    { id: 'total', titulo: 'Total', numero: true, clic: this.pacientes },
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
