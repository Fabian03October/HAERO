import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AuditoriaApi, SIN_FUENTE, filtroGuardado, mesActual, periodoTexto } from './auditoria-api';
import { DesgloseEntregas } from './desglose-entregas';
import { AZUL, DORADO, GraficaBarras, Serie } from './grafica-barras';
import { Columna, Fila, TablaReporte } from './tabla-reporte';
import { VistaGraficas } from './vista-graficas';
import { contadores, dia } from './auditoria-comun';

interface EntradaSalida {
  clave: string | null; descripcion: string | null; lote: string | null; caducidad: string | null; fuente: string | null;
  inicial: number; entradas: number; salidas: number; bajas: number; ajustes: number; saldoFinal: number; existencia: number;
}
type Modo = 'GENERAL' | 'ALMACEN' | 'FARMACIA' | 'ENTREGAS';
type Agrupar = 'CLAVE' | 'FUENTE' | 'LOTE';

/** Transparencia y Contabilidad no ven pacientes (el servidor también lo niega). */
export function veePacientes(puesto: string | undefined): boolean {
  return puesto !== 'AUXILIAR_TRANSPARENCIA' && puesto !== 'AUXILIAR_CONTABILIDAD';
}

// HU62, HU63: saldo inicial, entradas, salidas y saldo final por clave, fuente o lote, de las dos áreas juntas o de una; y lo que se
// entregó, partido por paciente, servicio, fuente o lo que se elija (DesgloseEntregas).
@Component({
  selector: 'app-entradas-salidas',
  imports: [FormsModule, DesgloseEntregas, GraficaBarras, TablaReporte, VistaGraficas],
  styleUrls: ['../../almacen/recepcion-almacen/recepcion-comun.css', '../../almacen/despacho/despacho-comun.css', './reportes.css'],
  template: `
    <header class="screen-heading">
      <p class="eyebrow">Auditoría · Solo lectura</p>
      <h1>Entradas y salidas</h1>
      <p>Con cuánto empezó el periodo, lo que entró, lo que salió y con cuánto terminó. En "Entregas a pacientes" ves quién lo consumió y de qué
        fuente. Da clic en una clave o fuente para ver sus lotes, y en un lote para ver a quién se le dio.</p>
    </header>

    <section class="card">
      <div class="report-filters">
        <select [ngModel]="modo()" (ngModelChange)="cambiarModo($event)" aria-label="Qué ver">
          <option value="GENERAL">Almacén y Farmacia juntos (piezas)</option>
          <option value="ALMACEN">Solo Almacén (cajas)</option>
          <option value="FARMACIA">Solo Farmacia (piezas)</option>
          <option value="ENTREGAS">Entregas a pacientes (por paciente, servicio, fuente…)</option>
        </select>
        @if (modo() !== 'ENTREGAS') {
          <select [ngModel]="agrupar()" (ngModelChange)="agrupar.set($event); consultar()" aria-label="Agrupar">
            <option value="CLAVE">Por clave (lotes sumados)</option>
            <option value="FUENTE">Por fuente</option>
            <option value="LOTE">Por lote</option>
          </select>
          <input [ngModel]="clave()" (ngModelChange)="clave.set($event)" (keyup.enter)="consultar()" placeholder="Clave (opcional)" />
          <select [ngModel]="fuente()" (ngModelChange)="fuente.set($event); consultar()" aria-label="Fuente">
            <option value="">Todas las fuentes</option>
            @for (f of fuentesConocidas; track f) { <option [value]="f">{{ f }}</option> }
          </select>
        }
      </div>
      @if (modo() === 'ENTREGAS') {
        <app-desglose-entregas [buscarInicial]="buscarEntregas()" [desdeInicial]="desde()" [hastaInicial]="hasta()" />
      } @else {
        <div class="report-filters">
          <label>Desde <input type="date" [ngModel]="desde()" (ngModelChange)="desde.set($event)" /></label>
          <label>hasta <input type="date" [ngModel]="hasta()" (ngModelChange)="hasta.set($event)" /></label>
          <button type="button" class="export-button" (click)="consultar()" [disabled]="cargando()">{{ cargando() ? 'Consultando…' : 'Consultar' }}</button>
        </div>
        @if (error()) { <div class="message error">{{ error() }}</div> }
        <div class="counters-row">
          @for (r of resumen(); track r[0]) { <span>{{ r[0] }}: <strong>{{ r[1].toLocaleString('es-MX') }}</strong> {{ unidad() }}</span> }
        </div>
        <app-vista-graficas>
          <div class="graficas" graficas>
            <app-grafica-barras [titulo]="'Entradas contra salidas (' + unidad() + ')'" [filas]="filas()" [series]="ambas" [etiqueta]="etiqueta()" [detalle]="detalle()"
              [clicable]="true" (elegir)="abrir($event)" />
            <app-grafica-barras [titulo]="'Entradas (' + unidad() + ')'" [filas]="filas()" [series]="entradas" [etiqueta]="etiqueta()" [detalle]="detalle()"
              [clicable]="true" (elegir)="abrir($event)" />
            <app-grafica-barras [titulo]="'Salidas (' + unidad() + ')'" [filas]="filas()" [series]="salidas" [etiqueta]="etiqueta()" [detalle]="detalle()"
              [clicable]="true" (elegir)="abrir($event)" />
          </div>
          <app-tabla-reporte [id]="'entradas-salidas-' + modo() + '-' + agrupar()" [titulo]="titulo()" [periodo]="periodo()"
            [columnas]="columnas()" [filas]="filas()" [resaltar]="marcar" [clicable]="true" (elegir)="abrir($event)" />
        </app-vista-graficas>
        @if (modo() === 'GENERAL') {
          <p class="card-help">Lo que pasa de Almacén a Farmacia no cuenta como entrada ni salida: va en "Ajustes y traspasos" y se cancela cuando Farmacia lo recibe.
            Las claves que no traen piezas por caja se cuentan por caja.</p>
        }
      }
    </section>
  `,
  styles: [contadores],
})
export class EntradasSalidasReporte {
  private readonly api = inject(AuditoriaApi);
  readonly fuentesConocidas = ['FONSABI · SAEAC', 'FONSABI · SADMI', 'FONSABI · SAEPGC', 'FONSABI · SFAS', 'FONSABI · SIN FUENTE', 'Entrada UNOPS',
    'Compra del hospital', 'Traspaso IMSS', 'Otra donación', SIN_FUENTE];
  readonly modo = filtroGuardado<Modo>('entradas-y-salidas', 'modo', 'GENERAL');
  readonly agrupar = filtroGuardado<Agrupar>('entradas-y-salidas', 'agrupar', 'CLAVE');
  readonly desde = signal(mesActual().desde);
  readonly hasta = signal(mesActual().hasta);
  readonly clave = signal('');
  readonly fuente = signal('');
  readonly buscarEntregas = signal('');
  readonly filas = signal<Fila[]>([]);
  readonly cargando = signal(false);
  readonly error = signal('');
  readonly periodo = signal('');
  readonly entradas: Serie[] = [{ id: 'entradas', titulo: 'Entradas', color: AZUL }];
  readonly salidas: Serie[] = [{ id: 'salidas', titulo: 'Salidas', color: DORADO }];
  readonly ambas = [...this.entradas, ...this.salidas];
  readonly marcar = (f: Fila) => f['fuente'] === SIN_FUENTE;
  // Cuenta las consultas: si se cambia de filtro mientras llega otra, solo vale la última.
  private consulta = 0;

  readonly unidad = computed(() => (this.modo() === 'ALMACEN' ? 'cajas' : 'piezas'));
  readonly etiqueta = computed(() => (this.agrupar() === 'FUENTE' ? 'fuente' : this.agrupar() === 'LOTE' ? 'lote' : 'clave'));
  readonly detalle = computed(() => (this.agrupar() === 'FUENTE' ? '' : 'descripcion'));
  readonly titulo = computed(() => ({ GENERAL: 'Entradas y salidas de Almacén y Farmacia (piezas)', ALMACEN: 'Entradas y salidas de Almacén (cajas)',
    FARMACIA: 'Entradas y salidas de Farmacia (piezas)', ENTREGAS: '' })[this.modo()] + { CLAVE: ' por clave', FUENTE: ' por fuente', LOTE: ' por lote' }[this.agrupar()]);
  readonly resumen = computed(() => {
    const suma = (id: string) => this.filas().reduce((t, f) => t + (Number(f[id]) || 0), 0);
    return [['Saldo inicial', 'inicial'], ['Entradas', 'entradas'], ['Salidas', 'salidas'], ['Bajas', 'bajas'], ['Ajustes', 'ajustes'], ['Saldo final', 'saldoFinal']]
      .map(([titulo, id]): [string, number] => [titulo, suma(id)]);
  });
  readonly columnas = computed<Columna[]>(() => [
    ...(this.agrupar() === 'FUENTE' ? [] : [{ id: 'clave', titulo: 'Clave' }, { id: 'descripcion', titulo: 'Medicamento' }]),
    ...(this.agrupar() === 'LOTE' ? [{ id: 'lote', titulo: 'Lote' }, { id: 'caducidad', titulo: 'Caducidad' }] : []),
    ...(this.agrupar() === 'CLAVE' ? [] : [{ id: 'fuente', titulo: 'Fuente' }]),
    { id: 'inicial', titulo: 'Saldo inicial', numero: true }, { id: 'entradas', titulo: 'Entradas', numero: true },
    { id: 'salidas', titulo: { GENERAL: 'Salidas (entregas y otras)', ALMACEN: 'Salidas (a Farmacia y otras)', FARMACIA: 'Salidas (entregas)', ENTREGAS: '' }[this.modo()], numero: true },
    { id: 'bajas', titulo: 'Bajas', numero: true }, { id: 'ajustes', titulo: this.modo() === 'GENERAL' ? 'Ajustes y traspasos' : 'Ajustes', numero: true },
    { id: 'saldoFinal', titulo: 'Saldo final', numero: true }, { id: 'existencia', titulo: 'Existencia hoy', numero: true }]);

  constructor() {
    this.consultar();
  }

  /** Clave o fuente → sus lotes; lote → a quién se le dio. */
  abrir(f: Fila): void {
    if (this.agrupar() === 'LOTE') {
      this.buscarEntregas.set(String(f['lote']));
      this.modo.set('ENTREGAS');
      return;
    }
    if (this.agrupar() === 'FUENTE') this.fuente.set(String(f['fuente']));
    else this.clave.set(String(f['clave']));
    this.agrupar.set('LOTE');
    this.consultar();
  }

  cambiarModo(modo: Modo): void {
    this.buscarEntregas.set('');
    this.modo.set(modo);
    this.filas.set([]);
    this.consultar();
  }

  consultar(): void {
    if (this.modo() === 'ENTREGAS') return;
    if (!this.desde() || !this.hasta() || this.desde() > this.hasta()) {
      this.error.set('Elige un periodo válido: la fecha inicial no puede ser después de la final.');
      return;
    }
    const esta = ++this.consulta;
    this.error.set('');
    this.cargando.set(true);
    this.api.get<EntradaSalida[]>('entradas-salidas', { desde: this.desde(), hasta: this.hasta(), clave: this.clave().trim(), fuente: this.fuente(),
      area: this.modo(), agrupar: this.agrupar() }).subscribe({
      next: (l) => {
        if (esta !== this.consulta) return;
        this.filas.set(l.map((r) => ({ ...r, caducidad: dia(r.caducidad) })));
        this.periodo.set(periodoTexto(this.desde(), this.hasta()));
        this.cargando.set(false);
      },
      error: (e) => { if (esta === this.consulta) { this.error.set(e?.error?.mensaje ?? 'No se pudo consultar el reporte.'); this.cargando.set(false); } },
    });
  }
}
