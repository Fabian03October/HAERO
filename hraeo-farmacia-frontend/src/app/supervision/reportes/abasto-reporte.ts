import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Session } from '../../auth/session';
import { AREAS_ENTREGA, AuditoriaApi, mesActual, periodoTexto, filtroGuardado } from './auditoria-api';
import { veePacientes } from './entradas-salidas';
import { GraficaBarras, Serie } from './grafica-barras';
import { Columna, Fila, TablaReporte } from './tabla-reporte';

interface Desabasto { clave: string; descripcion: string; veces: number; pacientes: number; piezas: number; primera: string; ultima: string }
interface PacienteDesabasto { fecha: string; area: string; receta: string; paciente: string; expediente: string; piezas: number; motivo: string; registro: string }
interface Rotacion { clave: string; nombreGenerico: string; cpm: number; existenciaActual: number; stockMaximo: number; cajasEnRiesgoDeMerma: number; estado: string }

const fechaHora = (f: string) => new Date(f).toLocaleString('es-MX', { dateStyle: 'short', timeStyle: 'short' });

// HU65: desabasto (cada "no hay medicamento", a qué pacientes afectó) y sobreabasto (existencia de más según el CPM).
@Component({
  selector: 'app-abasto-reporte',
  imports: [FormsModule, GraficaBarras, TablaReporte],
  styleUrls: ['../../almacen/recepcion-almacen/recepcion-comun.css', '../../almacen/despacho/despacho-comun.css', './reportes.css'],
  template: `
    <header class="screen-heading">
      <p class="eyebrow">Auditoría · Solo lectura</p>
      <h1>Desabasto y sobreabasto</h1>
      <p>Desabasto: cada vez que Farmacia marcó una clave como "Sin existencia" en una receta (Ventanilla, Quimioterapia u
        Hospitalización). Solo cuenta si se marcó así: lo que no se marca no aparece.
        @if (pacientes) { Da clic en las veces para ver a qué pacientes afectó. }</p>
    </header>

    <section class="card">
      <h2>Desabasto</h2>
      <div class="report-filters">
        <label>Desde <input type="date" [ngModel]="desde()" (ngModelChange)="desde.set($event)" /></label>
        <label>hasta <input type="date" [ngModel]="hasta()" (ngModelChange)="hasta.set($event)" /></label>
        <select [ngModel]="area()" (ngModelChange)="area.set($event)" aria-label="Área">
          <option value="">Todas las áreas</option>
          @for (a of areas; track a[0]) { <option [value]="a[0]">{{ a[1] }}</option> }
        </select>
        <input [ngModel]="clave()" (ngModelChange)="clave.set($event)" placeholder="Clave (opcional)" />
        <button type="button" class="export-button" (click)="consultar()" [disabled]="cargando()">{{ cargando() ? 'Consultando…' : 'Consultar' }}</button>
      </div>
      @if (error()) { <div class="message error">{{ error() }}</div> }
      <app-grafica-barras titulo="Claves que más veces faltaron" [filas]="desabasto()" [series]="serieVeces" etiqueta="clave" detalle="descripcion"
        [clicable]="pacientes" (elegir)="abrir($event)" />
      <app-tabla-reporte id="desabasto" titulo="Desabasto por clave" [periodo]="periodo()" [columnas]="columnasDesabasto"
        [filas]="desabasto()" (elegirCelda)="abrir($event.fila)" vacio="No se marcó ninguna clave sin existencia en este periodo." />
    </section>

    @if (detalleTitulo()) {
      <section class="card">
        <h2>{{ detalleTitulo() }}</h2>
        <app-tabla-reporte id="desabasto-pacientes" [titulo]="detalleTitulo()" [periodo]="periodo()" [columnas]="columnasPacientes"
          [filas]="detalle()" vacio="Cargando…" />
      </section>
    }

    <section class="card">
      <h2>Sobreabasto</h2>
      <p class="card-help">Claves de Almacén cuya existencia alcanza para 6 meses o más según su CPM (el mismo cálculo de "CPM por
        clave"), y las que tienen existencia pero ningún consumo. En cajas.</p>
      <app-grafica-barras titulo="Cajas que caducarían antes de usarse" [filas]="sobreabasto()" [series]="serieMerma" etiqueta="clave" detalle="nombreGenerico" />
      <app-tabla-reporte id="sobreabasto" titulo="Sobreabasto" [columnas]="columnasSobreabasto" [filas]="sobreabasto()"
        vacio="Ninguna clave tiene existencia de más." />
    </section>
  `,
})
export class AbastoReporte {
  private readonly api = inject(AuditoriaApi);
  readonly pacientes = veePacientes(inject(Session).usuarioActual()?.puesto);
  readonly areas = Object.entries(AREAS_ENTREGA);
  readonly desde = signal(mesActual().desde);
  readonly hasta = signal(mesActual().hasta);
  readonly area = filtroGuardado('abasto-reporte', 'area', '');
  readonly clave = signal('');
  readonly desabasto = signal<Fila[]>([]);
  readonly detalle = signal<Fila[]>([]);
  readonly detalleTitulo = signal('');
  readonly sobreabasto = signal<Fila[]>([]);
  readonly cargando = signal(false);
  readonly error = signal('');
  readonly periodo = signal('');

  readonly serieVeces: Serie[] = [{ id: 'veces', titulo: 'Veces que faltó' }];
  readonly serieMerma: Serie[] = [{ id: 'cajasEnRiesgoDeMerma', titulo: 'Cajas que caducarían' }];
  readonly columnasDesabasto: Columna[] = [
    { id: 'clave', titulo: 'Clave' }, { id: 'descripcion', titulo: 'Medicamento' },
    { id: 'veces', titulo: 'Veces que faltó', numero: true, clic: this.pacientes },
    { id: 'pacientes', titulo: 'Pacientes afectados', numero: true }, { id: 'piezas', titulo: 'Piezas no surtidas', numero: true },
    { id: 'primera', titulo: 'Primera vez' }, { id: 'ultima', titulo: 'Última vez' },
  ];
  readonly columnasPacientes: Columna[] = [
    { id: 'fecha', titulo: 'Fecha' }, { id: 'area', titulo: 'Área' }, { id: 'receta', titulo: 'Receta' }, { id: 'paciente', titulo: 'Paciente' },
    { id: 'expediente', titulo: 'Expediente' }, { id: 'piezas', titulo: 'Piezas', numero: true }, { id: 'motivo', titulo: 'Motivo' },
    { id: 'registro', titulo: 'Registró' },
  ];
  readonly columnasSobreabasto: Columna[] = [
    { id: 'clave', titulo: 'Clave' }, { id: 'nombreGenerico', titulo: 'Medicamento' }, { id: 'cpm', titulo: 'CPM (cajas/mes)', numero: true },
    { id: 'existenciaActual', titulo: 'Existencia', numero: true }, { id: 'stockMaximo', titulo: 'Máximo (6 meses)', numero: true },
    { id: 'meses', titulo: 'Alcanza para (meses)' }, { id: 'cajasEnRiesgoDeMerma', titulo: 'Cajas que caducarían', numero: true },
  ];

  constructor() {
    this.consultar();
    this.api.get<Rotacion[]>('sobreabasto').subscribe({
      next: (l) => this.sobreabasto.set(l.map((r) => ({
        ...r, meses: r.cpm > 0 ? (r.existenciaActual / r.cpm).toFixed(1) : 'Sin consumo',
      }))),
      error: () => this.sobreabasto.set([]),
    });
  }

  consultar(): void {
    if (!this.desde() || !this.hasta() || this.desde() > this.hasta()) {
      this.error.set('Elige un periodo válido: la fecha inicial no puede ser después de la final.');
      return;
    }
    this.error.set('');
    this.cargando.set(true);
    this.detalleTitulo.set('');
    this.api.get<Desabasto[]>('desabasto', { desde: this.desde(), hasta: this.hasta(), area: this.area(), clave: this.clave().trim() }).subscribe({
      next: (l) => {
        this.desabasto.set(l.map((d) => ({ ...d, primera: fechaHora(d.primera), ultima: fechaHora(d.ultima) })));
        this.periodo.set(periodoTexto(this.desde(), this.hasta()));
        this.cargando.set(false);
      },
      error: (e) => { this.error.set(e?.error?.mensaje ?? 'No se pudo consultar el reporte.'); this.cargando.set(false); },
    });
  }

  abrir(fila: Fila): void {
    this.detalleTitulo.set(`Pacientes sin ${fila['clave']}`);
    this.detalle.set([]);
    this.api.get<PacienteDesabasto[]>('pacientes/desabasto', { desde: this.desde(), hasta: this.hasta(), area: this.area(), clave: String(fila['clave']) }).subscribe({
      next: (l) => this.detalle.set(l.map((p) => ({ ...p, fecha: fechaHora(p.fecha), area: AREAS_ENTREGA[p.area] ?? p.area }))),
      error: (e) => this.error.set(e?.error?.mensaje ?? 'No se pudieron consultar los pacientes.'),
    });
  }
}
