import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Session } from '../../auth/session';
import { AREAS_ENTREGA, AuditoriaApi, SIN_FUENTE, mesActual, periodoTexto, filtroGuardado } from './auditoria-api';
import { Columna, Fila, TablaReporte } from './tabla-reporte';

interface EntradaSalida { clave: string; descripcion: string; entradas: number; salidas: number; bajas: number; ajustes: number; existencia: number }
interface Partida { fecha: string; area: string; receta: string; paciente: string; expediente: string; clave: string; descripcion: string; lote: string; fuente: string; piezas: number }

/** Transparencia y Contabilidad no ven pacientes (el servidor también lo niega). */
export function veePacientes(puesto: string | undefined): boolean {
  return puesto !== 'AUXILIAR_TRANSPARENCIA' && puesto !== 'AUXILIAR_CONTABILIDAD';
}

// HU63: entradas y salidas por clave (general) y el detalle por paciente y lote (desglosado).
@Component({
  selector: 'app-entradas-salidas',
  imports: [FormsModule, TablaReporte],
  styleUrls: ['../../almacen/recepcion-almacen/recepcion-comun.css', '../../almacen/despacho/despacho-comun.css', './reportes.css'],
  template: `
    <header class="screen-heading">
      <p class="eyebrow">Auditoría · Solo lectura</p>
      <h1>Entradas y salidas</h1>
      <p>General: por clave, lo que entró y salió en el periodo y la existencia de hoy, con los lotes sumados.
        @if (pacientes) { Desglosado: cada entrega con su paciente, lote, fuente y área. }</p>
    </header>

    <section class="card">
      <div class="report-filters">
        <select [ngModel]="modo()" (ngModelChange)="cambiarModo($event)" aria-label="Reporte">
          <option value="ALMACEN">General · Almacén (cajas)</option>
          <option value="FARMACIA">General · Farmacia (piezas)</option>
          @if (pacientes) { <option value="DESGLOSE">Desglosado por paciente y lote</option> }
        </select>
        <label>Desde <input type="date" [ngModel]="desde()" (ngModelChange)="desde.set($event)" /></label>
        <label>hasta <input type="date" [ngModel]="hasta()" (ngModelChange)="hasta.set($event)" /></label>
        <input [ngModel]="clave()" (ngModelChange)="clave.set($event)" placeholder="Clave (opcional)" />
        <input [ngModel]="fuente()" (ngModelChange)="fuente.set($event)" placeholder="Fuente (opcional)" list="fuentes-es" />
        <datalist id="fuentes-es">
          @for (f of fuentesConocidas; track f) { <option [value]="f"></option> }
        </datalist>
        @if (modo() === 'DESGLOSE') {
          <select [ngModel]="area()" (ngModelChange)="area.set($event)" aria-label="Área">
            <option value="">Todas las áreas</option>
            @for (a of areas; track a[0]) { <option [value]="a[0]">{{ a[1] }}</option> }
          </select>
          <input [ngModel]="lote()" (ngModelChange)="lote.set($event)" placeholder="Lote (opcional)" />
          <input [ngModel]="paciente()" (ngModelChange)="paciente.set($event)" placeholder="Paciente o expediente (opcional)" />
        }
        <button type="button" class="export-button" (click)="consultar()" [disabled]="cargando()">{{ cargando() ? 'Consultando…' : 'Consultar' }}</button>
      </div>
      @if (error()) { <div class="message error">{{ error() }}</div> }
      @if (modo() === 'DESGLOSE' && filas().length >= 5000) {
        <div class="message info">Se muestran los 5,000 renglones más recientes: acota el periodo o filtra por clave, lote o paciente.</div>
      }
      <app-tabla-reporte [id]="'entradas-salidas-' + modo()" [titulo]="titulo()" [periodo]="periodo()"
        [columnas]="columnas()" [filas]="filas()" [resaltar]="marcar" />
    </section>
  `,
})
export class EntradasSalidasReporte {
  private readonly api = inject(AuditoriaApi);
  readonly pacientes = veePacientes(inject(Session).usuarioActual()?.puesto);
  readonly areas = Object.entries(AREAS_ENTREGA);
  readonly fuentesConocidas = ['FONSABI · SAEAC', 'FONSABI · SADMI', 'FONSABI · SAEPGC', 'FONSABI · SFAS', 'Entrada UNOPS',
    'Compra del hospital', 'Traspaso IMSS', 'Otra donación', SIN_FUENTE];
  readonly modo = filtroGuardado<'ALMACEN' | 'FARMACIA' | 'DESGLOSE'>('entradas-salidas', 'modo', 'FARMACIA');
  readonly desde = signal(mesActual().desde);
  readonly hasta = signal(mesActual().hasta);
  readonly clave = signal('');
  readonly fuente = filtroGuardado('entradas-salidas', 'fuente', '');
  readonly area = filtroGuardado('entradas-salidas', 'area', '');
  readonly lote = signal('');
  readonly paciente = signal('');
  readonly filas = signal<Fila[]>([]);
  readonly cargando = signal(false);
  readonly error = signal('');
  readonly periodo = signal('');
  readonly marcar = (f: Fila) => f['fuente'] === SIN_FUENTE;

  readonly titulo = computed(() => ({
    ALMACEN: 'Entradas y salidas de Almacén (cajas)',
    FARMACIA: 'Entradas y salidas de Farmacia (piezas)',
    DESGLOSE: 'Entregas por paciente y lote',
  })[this.modo()]);

  readonly columnas = computed<Columna[]>(() => this.modo() === 'DESGLOSE'
    ? [{ id: 'fecha', titulo: 'Fecha' }, { id: 'area', titulo: 'Área' }, { id: 'receta', titulo: 'Receta' }, { id: 'paciente', titulo: 'Paciente' },
      { id: 'expediente', titulo: 'Expediente' }, { id: 'clave', titulo: 'Clave' }, { id: 'descripcion', titulo: 'Medicamento' },
      { id: 'lote', titulo: 'Lote' }, { id: 'fuente', titulo: 'Fuente' }, { id: 'piezas', titulo: 'Piezas', numero: true }]
    : [{ id: 'clave', titulo: 'Clave' }, { id: 'descripcion', titulo: 'Medicamento' }, { id: 'entradas', titulo: 'Entradas', numero: true },
      { id: 'salidas', titulo: this.modo() === 'ALMACEN' ? 'Salidas (a Farmacia y otras)' : 'Salidas (entregas)', numero: true },
      { id: 'bajas', titulo: 'Bajas', numero: true }, { id: 'ajustes', titulo: 'Ajustes', numero: true },
      { id: 'existencia', titulo: 'Existencia hoy', numero: true }]);

  constructor() {
    this.consultar();
  }

  cambiarModo(modo: 'ALMACEN' | 'FARMACIA' | 'DESGLOSE'): void {
    this.modo.set(modo);
    this.filas.set([]);
    this.consultar();
  }

  consultar(): void {
    if (!this.desde() || !this.hasta() || this.desde() > this.hasta()) {
      this.error.set('Elige un periodo válido: la fecha inicial no puede ser después de la final.');
      return;
    }
    this.error.set('');
    this.cargando.set(true);
    const base = { desde: this.desde(), hasta: this.hasta(), clave: this.clave().trim(), fuente: this.fuente().trim() };
    const fin = () => { this.periodo.set(periodoTexto(this.desde(), this.hasta())); this.cargando.set(false); };
    const fallo = (e: { error?: { mensaje?: string } }) => { this.error.set(e?.error?.mensaje ?? 'No se pudo consultar el reporte.'); this.cargando.set(false); };
    if (this.modo() === 'DESGLOSE') {
      this.api.get<Partida[]>('pacientes/desglose', { ...base, area: this.area(), lote: this.lote().trim(), paciente: this.paciente().trim() }).subscribe({
        next: (l) => { this.filas.set(l.map((p) => ({ ...p, fecha: new Date(p.fecha).toLocaleString('es-MX', { dateStyle: 'short', timeStyle: 'short' }), area: AREAS_ENTREGA[p.area] ?? p.area }))); fin(); },
        error: fallo,
      });
    } else {
      this.api.get<EntradaSalida[]>('entradas-salidas', { ...base, area: this.modo() }).subscribe({
        next: (l) => { this.filas.set(l as unknown as Fila[]); fin(); },
        error: fallo,
      });
    }
  }
}
