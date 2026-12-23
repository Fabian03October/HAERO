import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AREAS_ENTREGA, AuditoriaApi, mesActual, periodoTexto } from './auditoria-api';
import { Columna, Fila, TablaReporte } from './tabla-reporte';

interface RecetasClave { clave: string; descripcion: string; area: string; recetas: number; indicadas: number; entregadas: number }
interface LoteEntregado { lote: string; caducidad: string; area: string; fuente: string; fabricante: string | null; recetas: number; piezas: number }

const AREAS = Object.keys(AREAS_ENTREGA);

// Recetas "genéricas" para Transparencia: por clave (sin pacientes), cuántas recetas, piezas indicadas y entregadas por área; clic = sus lotes.
@Component({
  selector: 'app-recetas-clave',
  imports: [FormsModule, TablaReporte],
  styleUrls: ['../../almacen/recepcion-almacen/recepcion-comun.css', '../../almacen/despacho/despacho-comun.css', './reportes.css'],
  template: `
    <header class="screen-heading">
      <p class="eyebrow">Transparencia · Solo lectura</p>
      <h1>Recetas por clave</h1>
      <p>Por cada clave, en el periodo: cuántas recetas la pidieron, cuántas piezas se indicaron y cuántas se entregaron, y lo entregado
        en cada área. Sin datos de pacientes y sin contar recetas canceladas. Da clic en una clave para ver con qué lotes se surtió.</p>
    </header>
    <section class="card">
      <div class="report-filters">
        <label>Desde <input type="date" [ngModel]="desde()" (ngModelChange)="desde.set($event)" /></label>
        <label>hasta <input type="date" [ngModel]="hasta()" (ngModelChange)="hasta.set($event)" /></label>
        <input [ngModel]="clave()" (ngModelChange)="clave.set($event)" placeholder="Clave (opcional)" />
        <button type="button" class="export-button" (click)="consultar()" [disabled]="cargando()">{{ cargando() ? 'Consultando…' : 'Consultar' }}</button>
      </div>
      @if (error()) { <div class="message error">{{ error() }}</div> }
      <app-tabla-reporte id="recetas-clave" titulo="Recetas por clave" [periodo]="periodo()" [columnas]="columnas" [filas]="filas()"
        [clicable]="true" (elegir)="verLotes($event)" vacio="No hubo recetas en este periodo." />
      @if (elegida()) {
        <p class="drill"><strong>Lotes con que se surtió {{ elegida() }}</strong>
          <button type="button" class="link-button" (click)="elegida.set('')">Cerrar</button></p>
        <app-tabla-reporte id="recetas-clave-lotes" [titulo]="'Lotes entregados de ' + elegida()" [periodo]="periodo()" [columnas]="columnasLotes"
          [filas]="filasLotes()" vacio="No se entregó en este periodo." />
      }
    </section>
  `,
  styles: [`.drill { margin: 8px 0; font-size: 13px; }`],
})
export class RecetasClaveReporte {
  private readonly api = inject(AuditoriaApi);
  readonly desde = signal(mesActual().desde);
  readonly hasta = signal(mesActual().hasta);
  readonly clave = signal('');
  readonly datos = signal<RecetasClave[]>([]);
  readonly lotes = signal<LoteEntregado[]>([]);
  readonly elegida = signal('');
  readonly cargando = signal(false);
  readonly error = signal('');
  readonly periodo = signal('');

  readonly columnas: Columna[] = [
    { id: 'clave', titulo: 'Clave' }, { id: 'descripcion', titulo: 'Medicamento' }, { id: 'recetas', titulo: 'Recetas', numero: true },
    { id: 'indicadas', titulo: 'Piezas indicadas', numero: true }, { id: 'entregadas', titulo: 'Piezas entregadas', numero: true },
    ...AREAS.map((a) => ({ id: a, titulo: `Entregadas en ${AREAS_ENTREGA[a]}`, numero: true })),
  ];
  readonly columnasLotes: Columna[] = [
    { id: 'lote', titulo: 'Lote' }, { id: 'caducidad', titulo: 'Caducidad' }, { id: 'area', titulo: 'Área' }, { id: 'fuente', titulo: 'Fuente' },
    { id: 'fabricante', titulo: 'Fabricante' }, { id: 'recetas', titulo: 'Recetas', numero: true }, { id: 'piezas', titulo: 'Piezas', numero: true },
  ];

  // Las recetas se suman por área: una receta que pide la clave en dos áreas no existe (el área sale del folio).
  readonly filas = computed<Fila[]>(() => {
    const porClave = new Map<string, Fila>();
    for (const r of this.datos()) {
      const f = porClave.get(r.clave) ?? { clave: r.clave, descripcion: r.descripcion, recetas: 0, indicadas: 0, entregadas: 0 };
      f['recetas'] = Number(f['recetas']) + r.recetas;
      f['indicadas'] = Number(f['indicadas']) + r.indicadas;
      f['entregadas'] = Number(f['entregadas']) + r.entregadas;
      f[r.area] = Number(f[r.area] ?? 0) + r.entregadas;
      porClave.set(r.clave, f);
    }
    return [...porClave.values()];
  });
  readonly filasLotes = computed<Fila[]>(() => this.lotes().map((l) => ({
    ...l, caducidad: l.caducidad.split('-').reverse().join('/'), area: AREAS_ENTREGA[l.area] ?? l.area,
  })));

  constructor() {
    this.consultar();
  }

  consultar(): void {
    this.error.set('');
    this.elegida.set('');
    this.cargando.set(true);
    this.api.get<RecetasClave[]>('transparencia/recetas-clave', { desde: this.desde(), hasta: this.hasta(), clave: this.clave().trim() }).subscribe({
      next: (l) => { this.datos.set(l); this.periodo.set(periodoTexto(this.desde(), this.hasta())); this.cargando.set(false); },
      error: (e) => { this.error.set(e?.error?.mensaje ?? 'No se pudo consultar el reporte.'); this.cargando.set(false); },
    });
  }

  verLotes(f: Fila): void {
    this.elegida.set(String(f['clave']));
    this.lotes.set([]);
    this.api.get<LoteEntregado[]>('transparencia/recetas-clave/lotes', { desde: this.desde(), hasta: this.hasta(), clave: String(f['clave']) })
      .subscribe({ next: (l) => this.lotes.set(l), error: (e) => this.error.set(e?.error?.mensaje ?? 'No se pudieron consultar los lotes.') });
  }
}
