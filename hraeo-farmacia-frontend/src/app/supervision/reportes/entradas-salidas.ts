import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Session } from '../../auth/session';
import { AREAS_ENTREGA, AuditoriaApi, SIN_FUENTE, mesActual, periodoTexto, filtroGuardado } from './auditoria-api';
import { AZUL, GraficaBarras, Serie } from './grafica-barras';
import { Columna, Fila, TablaReporte } from './tabla-reporte';
import { VistaGraficas } from './vista-graficas';
import { dia } from './auditoria-comun';

interface EntradaSalida {
  clave: string | null; descripcion: string | null; lote: string | null; caducidad: string | null; fuente: string | null;
  inicial: number; entradas: number; salidas: number; bajas: number; ajustes: number; saldoFinal: number; existencia: number;
}
type Modo = 'ALMACEN' | 'FARMACIA' | 'DESGLOSE' | 'PACIENTE';
type Agrupar = 'CLAVE' | 'FUENTE' | 'LOTE';
interface Partida { fecha: string; area: string; receta: string; paciente: string; expediente: string; clave: string; descripcion: string; lote: string; fuente: string; piezas: number }

/** Transparencia y Contabilidad no ven pacientes (el servidor también lo niega). */
export function veePacientes(puesto: string | undefined): boolean {
  return puesto !== 'AUXILIAR_TRANSPARENCIA' && puesto !== 'AUXILIAR_CONTABILIDAD';
}

/** Lo que se llevó cada paciente de cada clave, sin importar lote ni fuente. */
export function porPacienteYClave(partidas: Pick<Partida, 'area' | 'receta' | 'paciente' | 'expediente' | 'clave' | 'descripcion' | 'piezas'>[]): Fila[] {
  const m = new Map<string, { base: Fila; piezas: number; recetas: Set<string>; areas: Set<string> }>();
  for (const p of partidas) {
    const llave = `${p.expediente || p.paciente}|${p.clave}`;
    let g = m.get(llave);
    if (!g) {
      g = { base: { paciente: p.paciente, expediente: p.expediente, clave: p.clave, descripcion: p.descripcion }, piezas: 0, recetas: new Set(), areas: new Set() };
      m.set(llave, g);
    }
    g.piezas += p.piezas;
    g.recetas.add(p.receta);
    g.areas.add(AREAS_ENTREGA[p.area] ?? p.area);
  }
  return [...m.values()].map((g): Fila => ({ ...g.base, piezas: g.piezas, recetas: g.recetas.size, area: [...g.areas].join(', ') }))
    .sort((a, b) => String(a['paciente']).localeCompare(String(b['paciente'])) || String(a['clave']).localeCompare(String(b['clave'])));
}

// HU63: saldo inicial, entradas, salidas y saldo final por clave, fuente o lote (general), y a qué paciente y área se fue (desglosado).
@Component({
  selector: 'app-entradas-salidas',
  imports: [FormsModule, GraficaBarras, TablaReporte, VistaGraficas],
  styleUrls: ['../../almacen/recepcion-almacen/recepcion-comun.css', '../../almacen/despacho/despacho-comun.css', './reportes.css'],
  template: `
    <header class="screen-heading">
      <p class="eyebrow">Auditoría · Solo lectura</p>
      <h1>Entradas y salidas</h1>
      <p>General: con cuánto empezó el periodo, lo que entró y salió, con cuánto terminó y lo que hay hoy; por clave, por fuente o por lote.
        Da clic en una clave o fuente para ver sus lotes. @if (pacientes) { Da clic en un lote para ver a qué pacientes y áreas se fue. }</p>
    </header>

    <section class="card">
      <div class="report-filters">
        <select [ngModel]="modo()" (ngModelChange)="cambiarModo($event)" aria-label="Reporte">
          <option value="ALMACEN">General · Almacén (cajas)</option>
          <option value="FARMACIA">General · Farmacia (piezas)</option>
          @if (pacientes) {
            <option value="PACIENTE">Por paciente y clave (lotes sumados)</option>
            <option value="DESGLOSE">Desglosado por paciente y lote</option>
          }
        </select>
        @if (!porPaciente()) {
          <select [ngModel]="agrupar()" (ngModelChange)="agrupar.set($event); consultar()" aria-label="Agrupar">
            <option value="CLAVE">Por clave</option>
            <option value="FUENTE">Por fuente</option>
            <option value="LOTE">Por lote</option>
          </select>
        }
        <label>Desde <input type="date" [ngModel]="desde()" (ngModelChange)="desde.set($event)" /></label>
        <label>hasta <input type="date" [ngModel]="hasta()" (ngModelChange)="hasta.set($event)" /></label>
        <input [ngModel]="clave()" (ngModelChange)="clave.set($event)" placeholder="Clave (opcional)" />
        <input [ngModel]="fuente()" (ngModelChange)="fuente.set($event)" placeholder="Fuente (opcional)" list="fuentes-es" />
        <datalist id="fuentes-es">
          @for (f of fuentesConocidas; track f) { <option [value]="f"></option> }
        </datalist>
        @if (porPaciente()) {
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
      @if (porPaciente() && recortado()) {
        <div class="message info">Solo se tomaron las 5,000 entregas más recientes, así que los totales están incompletos: acota el periodo o filtra por clave, lote o paciente.</div>
      }
      <app-vista-graficas [hay]="!porPaciente()">
        <div class="graficas" graficas>
          @for (s of series; track s.id) {
            <app-grafica-barras [titulo]="(s.id === 'entradas' ? 'Lo que más entró' : 'Lo que más salió') + (modo() === 'ALMACEN' ? ' (cajas)' : ' (piezas)')" [filas]="filas()" [series]="[s]"
              [etiqueta]="agrupar() === 'FUENTE' ? 'fuente' : agrupar() === 'LOTE' ? 'lote' : 'clave'" [detalle]="agrupar() === 'FUENTE' ? '' : 'descripcion'"
              [clicable]="agrupar() !== 'LOTE' || pacientes" (elegir)="abrir($event)" />
          }
        </div>
      <app-tabla-reporte [id]="'entradas-salidas-' + modo() + (porPaciente() || agrupar() === 'CLAVE' ? '' : '-' + agrupar())" [titulo]="titulo()" [periodo]="periodo()"
        [columnas]="columnas()" [filas]="filas()" [resaltar]="marcar"
        [clicable]="!porPaciente() && (agrupar() !== 'LOTE' || pacientes)" (elegir)="abrir($event)" />
      </app-vista-graficas>
    </section>
  `,
})
export class EntradasSalidasReporte {
  private readonly api = inject(AuditoriaApi);
  readonly pacientes = veePacientes(inject(Session).usuarioActual()?.puesto);
  readonly areas = Object.entries(AREAS_ENTREGA);
  readonly fuentesConocidas = ['FONSABI · SAEAC', 'FONSABI · SADMI', 'FONSABI · SAEPGC', 'FONSABI · SFAS', 'Entrada UNOPS',
    'Compra del hospital', 'Traspaso IMSS', 'Otra donación', SIN_FUENTE];
  readonly modo = filtroGuardado<Modo>('entradas-salidas', 'modo', 'FARMACIA');
  readonly agrupar = filtroGuardado<Agrupar>('entradas-salidas', 'agrupar', 'CLAVE');
  readonly porPaciente = computed(() => this.modo() === 'DESGLOSE' || this.modo() === 'PACIENTE');
  readonly recortado = signal(false);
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
  readonly series: Serie[] = [{ id: 'entradas', titulo: 'Entradas', color: AZUL }, { id: 'salidas', titulo: 'Salidas' }];
  readonly marcar = (f: Fila) => f['fuente'] === SIN_FUENTE;

  readonly titulo = computed(() => ({
    ALMACEN: 'Entradas y salidas de Almacén (cajas)',
    FARMACIA: 'Entradas y salidas de Farmacia (piezas)',
    DESGLOSE: 'Entregas por paciente y lote',
    PACIENTE: 'Entregas por paciente y clave',
  })[this.modo()] + (this.porPaciente() ? '' : { CLAVE: ' por clave', FUENTE: ' por fuente', LOTE: ' por lote' }[this.agrupar()]));

  readonly columnas = computed<Columna[]>(() => this.modo() === 'PACIENTE'
    ? [{ id: 'paciente', titulo: 'Paciente' }, { id: 'expediente', titulo: 'Expediente' }, { id: 'clave', titulo: 'Clave' },
      { id: 'descripcion', titulo: 'Medicamento' }, { id: 'area', titulo: 'Área' }, { id: 'recetas', titulo: 'Recetas' }, { id: 'piezas', titulo: 'Piezas', numero: true }]
    : this.modo() === 'DESGLOSE'
    ? [{ id: 'fecha', titulo: 'Fecha' }, { id: 'area', titulo: 'Área' }, { id: 'receta', titulo: 'Receta' }, { id: 'paciente', titulo: 'Paciente' },
      { id: 'expediente', titulo: 'Expediente' }, { id: 'clave', titulo: 'Clave' }, { id: 'descripcion', titulo: 'Medicamento' },
      { id: 'lote', titulo: 'Lote' }, { id: 'fuente', titulo: 'Fuente' }, { id: 'piezas', titulo: 'Piezas', numero: true }]
    : [...(this.agrupar() === 'FUENTE' ? [] : [{ id: 'clave', titulo: 'Clave' }, { id: 'descripcion', titulo: 'Medicamento' }]),
      ...(this.agrupar() === 'LOTE' ? [{ id: 'lote', titulo: 'Lote' }, { id: 'caducidad', titulo: 'Caducidad' }] : []),
      ...(this.agrupar() === 'CLAVE' ? [] : [{ id: 'fuente', titulo: 'Fuente' }]),
      { id: 'inicial', titulo: 'Saldo inicial', numero: true }, { id: 'entradas', titulo: 'Entradas', numero: true },
      { id: 'salidas', titulo: this.modo() === 'ALMACEN' ? 'Salidas (a Farmacia y otras)' : 'Salidas (entregas)', numero: true },
      { id: 'bajas', titulo: 'Bajas', numero: true }, { id: 'ajustes', titulo: 'Ajustes', numero: true },
      { id: 'saldoFinal', titulo: 'Saldo final', numero: true }, { id: 'existencia', titulo: 'Existencia hoy', numero: true }]);

  constructor() {
    this.consultar();
  }

  /** Clave o fuente → sus lotes; lote → los pacientes y áreas a donde se fue. */
  abrir(f: Fila): void {
    if (this.agrupar() === 'LOTE') {
      this.clave.set(String(f['clave']));
      this.lote.set(String(f['lote']));
      this.paciente.set('');
      this.area.set('');
      this.cambiarModo('DESGLOSE');
      return;
    }
    if (this.agrupar() === 'FUENTE') this.fuente.set(String(f['fuente']));
    else this.clave.set(String(f['clave']));
    this.agrupar.set('LOTE');
    this.consultar();
  }

  cambiarModo(modo: Modo): void {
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
    this.filas.set([]);
    this.recortado.set(false);
    const base = { desde: this.desde(), hasta: this.hasta(), clave: this.clave().trim(), fuente: this.fuente().trim() };
    const fin = () => { this.periodo.set(periodoTexto(this.desde(), this.hasta())); this.cargando.set(false); };
    const fallo = (e: { error?: { mensaje?: string } }) => { this.error.set(e?.error?.mensaje ?? 'No se pudo consultar el reporte.'); this.cargando.set(false); };
    if (this.porPaciente()) {
      this.api.get<Partida[]>('pacientes/desglose', { ...base, area: this.area(), lote: this.lote().trim(), paciente: this.paciente().trim() }).subscribe({
        next: (l) => { this.recortado.set(l.length >= 5000); this.filas.set(this.modo() === 'PACIENTE' ? porPacienteYClave(l) : l.map((p) => ({ ...p, fecha: new Date(p.fecha).toLocaleString('es-MX', { dateStyle: 'short', timeStyle: 'short' }), area: AREAS_ENTREGA[p.area] ?? p.area }))); fin(); },
        error: fallo,
      });
    } else {
      this.api.get<EntradaSalida[]>('entradas-salidas', { ...base, area: this.modo(), agrupar: this.agrupar() }).subscribe({
        next: (l) => { this.filas.set(l.map((r) => ({ ...r, caducidad: dia(r.caducidad) }))); fin(); },
        error: fallo,
      });
    }
  }
}
