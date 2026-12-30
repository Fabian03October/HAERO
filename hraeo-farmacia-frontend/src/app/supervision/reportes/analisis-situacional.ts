import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Session } from '../../auth/session';
import { AREAS_ENTREGA, AuditoriaApi, filtroGuardado, periodoTexto } from './auditoria-api';
import { veePacientes } from './entradas-salidas';
import { AZUL, DORADO, GRIS, GUINDA, GraficaBarras, Serie } from './grafica-barras';
import { ClaveSituacion, DIAS_RIESGO, Estado, Filtros, Situacion, TODO_FONSABI, analizar, contar, esDelFondo, fondoDe } from './situacion';
import { Columna, Fila, TablaReporte } from './tabla-reporte';
import { VistaGraficas } from './vista-graficas';

interface PacienteDesabasto { fecha: string; area: string; receta: string; paciente: string; expediente: string; piezas: number; motivo: string; registro: string }
type Comparar = 'SERVICIO' | 'SUBAREA' | 'FONDO';

const SUBAREAS: Record<string, string> = { FARMACIA: 'Farmacia', ALMACEN: 'Almacén' };
const ESTADOS: { id: Estado; titulo: string; color: string; ayuda: string }[] = [
  { id: 'DESABASTO', titulo: 'Desabasto', color: GUINDA, ayuda: 'Le faltó a algún paciente en el periodo, o se usa y hoy no hay nada.' },
  { id: 'RIESGO', titulo: 'En riesgo', color: DORADO, ayuda: 'Todavía hay, pero alcanza para menos de 30 días: es lo que puede llegar a faltar.' },
  { id: 'ABASTO', titulo: 'Abasto', color: AZUL, ayuda: 'Alcanza para entre 1 y 6 meses.' },
  { id: 'SOBREABASTO', titulo: 'Sobreabasto', color: '#3a9f74', ayuda: 'Alcanza para más de 6 meses: puede caducar antes de usarse.' },
  { id: 'SIN_CONSUMO', titulo: 'Sin consumo', color: GRIS, ayuda: 'Hay existencia y nadie lo usó en el periodo.' },
];
/** Qué se mide de cada clave según lo que se está viendo. */
const MEDIDA: Record<Estado, [keyof ClaveSituacion & string, string, string]> = {
  DESABASTO: ['faltaron', 'Claves que más faltaron', 'Piezas que no se entregaron'],
  RIESGO: ['paraRiesgo', 'Lo que falta para cubrir 30 días', 'Piezas que faltan'],
  ABASTO: ['existencia', 'Claves con más existencia', 'Piezas'],
  SOBREABASTO: ['deMas', 'Lo que hay de más (arriba de 6 meses)', 'Piezas de más'],
  SIN_CONSUMO: ['existencia', 'Existencia que nadie usó', 'Piezas'],
};
const fechaHora = (f: string) => new Date(f).toLocaleString('es-MX', { dateStyle: 'short', timeStyle: 'short' });
const diaLocal = (d: Date) => d.toLocaleDateString('en-CA');

// Análisis situacional (antes "Desabasto y sobreabasto", HU65): cómo está cada clave por periodo, servicio, subárea y fondo.
@Component({
  selector: 'app-analisis-situacional',
  imports: [FormsModule, GraficaBarras, TablaReporte, VistaGraficas],
  styleUrls: ['../../almacen/recepcion-almacen/recepcion-comun.css', '../../almacen/despacho/despacho-comun.css', './reportes.css'],
  template: `
    <header class="screen-heading">
      <p class="eyebrow">Auditoría · Solo lectura</p>
      <h1>Análisis situacional</h1>
      <p>Qué falta, qué puede faltar, qué está bien y qué sobra. Elige qué ver y con quién compararlo; todo cambia al momento.</p>
    </header>

    <section class="card">
      <div class="estados" role="group" aria-label="Qué ver">
        <button type="button" [class.activo]="!estado()" [attr.aria-pressed]="!estado()" (click)="ver('')">Todo <b>{{ todas().length }}</b></button>
        @for (e of estados; track e.id) {
          <button type="button" [class.activo]="estado() === e.id" [attr.aria-pressed]="estado() === e.id" [title]="e.ayuda" (click)="ver(e.id)">
            <i [style.background]="e.color"></i>{{ e.titulo }} <b>{{ cuenta(e.id) }}</b></button>
        }
      </div>
      <div class="report-filters">
        <label>Desde <input type="date" [ngModel]="desde()" (ngModelChange)="desde.set($event)" /></label>
        <label>hasta <input type="date" [ngModel]="hasta()" (ngModelChange)="hasta.set($event)" /></label>
        <button type="button" class="export-button" (click)="consultar()" [disabled]="cargando()">{{ cargando() ? 'Consultando…' : 'Consultar periodo' }}</button>
      </div>
      <div class="report-filters">
        <select [ngModel]="servicio()" (ngModelChange)="servicio.set($event); detalleTitulo.set('')" aria-label="Servicio">
          <option value="">Todos los servicios</option>
          @for (s of servicios; track s[0]) { <option [value]="s[0]">{{ s[1] }}</option> }
        </select>
        <select [ngModel]="subarea()" (ngModelChange)="subarea.set($event)" aria-label="Subárea">
          <option value="">Almacén y Farmacia</option>
          @for (s of subareas; track s[0]) { <option [value]="s[0]">Solo lo que hay en {{ s[1] }}</option> }
        </select>
        <select [ngModel]="fondo()" (ngModelChange)="fondo.set($event)" aria-label="Fuente de financiamiento">
          <option value="">Todas las fuentes de financiamiento</option>
          <option [value]="todoFonsabi">{{ todoFonsabi }}</option>
          @for (f of fondos(); track f) { <option [value]="f">{{ f }}</option> }
        </select>
        <input [ngModel]="clave()" (ngModelChange)="clave.set($event)" placeholder="Clave o medicamento (opcional)" />
      </div>
      @if (error()) { <div class="message error">{{ error() }}</div> }

      @if (todas().length) {
        <div class="general" role="img" [attr.aria-label]="leerGeneral()">
          @for (g of general(); track g.id) { <i [style.flex-grow]="g.cuantas" [style.background]="g.color" [title]="g.titulo + ': ' + g.cuantas + ' claves (' + g.porcentaje + ')'"></i> }
        </div>
        <p class="general-texto">
          @for (g of general(); track g.id) { <span><i [style.background]="g.color"></i>{{ g.titulo }} <b>{{ g.porcentaje }}</b> <small>({{ g.cuantas }} claves)</small></span> }
        </p>
        <p class="card-help">{{ explicacion() }}</p>
      }
    </section>

    <section class="card">
      <app-vista-graficas>
        <div graficas>
          <div class="report-filters comparar">
            <label>Comparar por
              <select [ngModel]="comparar()" (ngModelChange)="comparar.set($event)">
                <option value="SERVICIO">Servicio (Hospitalización, Quimioterapia…)</option>
                <option value="SUBAREA">Subárea (Almacén y Farmacia)</option>
                <option value="FONDO">Fuente de financiamiento</option>
              </select>
            </label>
          </div>
          <div class="graficas">
            <app-grafica-barras [titulo]="tituloComparativa()" [filas]="comparativa()" [series]="seriesComparativa()" etiqueta="nombre" />
            <app-grafica-barras titulo="De qué fuente es lo que hay hoy (piezas)" [filas]="porFondo()" inicial="dona" />
            <app-grafica-barras [titulo]="medida()[1]" [filas]="mayores()" [series]="serieMedida()" etiqueta="clave" detalle="descripcion"
              [clicable]="pacientes" (elegir)="abrir($event)" />
            <app-grafica-barras titulo="Quién lo consume (piezas del periodo)" [filas]="porServicio()" inicial="dona" />
          </div>
        </div>
        <app-tabla-reporte id="analisis-situacional" [titulo]="tituloTabla()" [periodo]="periodo()" [columnas]="columnas" [filas]="filas()"
          (elegirCelda)="abrir($event.fila)" vacio="Ninguna clave está así con estos filtros." />
      </app-vista-graficas>
    </section>

    @if (detalleTitulo()) {
      <section class="card">
        <h2>{{ detalleTitulo() }}</h2>
        <app-tabla-reporte id="desabasto-pacientes" [titulo]="detalleTitulo()" [periodo]="periodo()" [columnas]="columnasPacientes"
          [filas]="detalle()" [vacio]="cargandoDetalle() ? 'Cargando…' : 'A ningún paciente le faltó esta clave en el periodo.'" />
      </section>
    }
  `,
  styles: [`
    .card + .card { margin-top: 16px; }
    .estados { display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 14px; }
    .estados button { display: inline-flex; gap: 7px; align-items: center; padding: 8px 14px; border: 1px solid var(--color-border-campo); border-radius: 999px; background: var(--color-card); font: inherit; font-size: 13px; cursor: pointer; }
    .estados button.activo { border-color: var(--color-guinda-medio); background: var(--color-guinda-suave); font-weight: 700; }
    .estados button:focus-visible { outline: 2px solid var(--color-guinda-medio); }
    .estados i, .general-texto i { display: inline-block; width: 10px; height: 10px; border-radius: 3px; }
    .general { display: flex; gap: 2px; height: 26px; margin: 6px 0 8px; border-radius: 8px; overflow: hidden; }
    .general i { flex: 1 1 0; min-width: 3px; }
    .general-texto { display: flex; flex-wrap: wrap; gap: 4px 18px; margin: 0 0 10px; font-size: 13px; }
    .general-texto span { display: inline-flex; gap: 6px; align-items: center; }
    .comparar select { flex: none; }
  `],
})
export class AnalisisSituacional {
  private readonly api = inject(AuditoriaApi);
  readonly pacientes = veePacientes(inject(Session).usuarioActual()?.puesto);
  readonly estados = ESTADOS;
  readonly todoFonsabi = TODO_FONSABI;
  readonly servicios = Object.entries(AREAS_ENTREGA);
  readonly subareas = Object.entries(SUBAREAS);
  readonly hasta = signal(diaLocal(new Date()));
  // Tres meses: con menos días, el consumo de un medicamento que se pide poco engaña.
  readonly desde = signal(diaLocal(new Date(new Date().getFullYear(), new Date().getMonth() - 3, new Date().getDate())));
  readonly servicio = filtroGuardado('situacion', 'servicio', '');
  readonly subarea = filtroGuardado('situacion', 'subarea', '');
  readonly fondo = filtroGuardado('situacion', 'fondo', '');
  readonly comparar = filtroGuardado<Comparar>('situacion', 'comparar', 'SERVICIO');
  readonly clave = signal('');
  readonly estado = signal<Estado | ''>('');
  readonly datos = signal<Situacion>({ dias: 1, existencias: [], consumo: [], faltas: [] });
  readonly periodo = signal('');
  // El periodo que se consultó (las fechas de arriba pueden haber cambiado sin consultar).
  private consultado = { desde: '', hasta: '' };
  readonly cargando = signal(false);
  readonly error = signal('');
  readonly detalle = signal<Fila[]>([]);
  readonly detalleTitulo = signal('');
  readonly cargandoDetalle = signal(false);

  private readonly filtros = computed<Filtros>(() => ({ servicio: this.servicio(), subarea: this.subarea(), fondo: this.fondo(), clave: this.clave() }));
  readonly todas = computed(() => analizar(this.datos(), this.filtros()));
  readonly elegidas = computed(() => this.todas().filter((c) => !this.estado() || c.estado === this.estado()));
  readonly fondos = computed(() => {
    const d = this.datos();
    return [...new Set([...d.existencias, ...d.consumo].map((x) => fondoDe(x.fuente)))].sort((a, b) => a.localeCompare(b));
  });

  readonly general = computed(() => {
    const total = this.todas().length;
    return ESTADOS.map((e) => ({ ...e, cuantas: contar(this.todas(), e.id) })).filter((e) => e.cuantas)
      .map((e) => ({ ...e, porcentaje: e.cuantas / total < 0.01 ? '< 1 %' : `${Math.round((e.cuantas / total) * 100)} %` }));
  });

  readonly explicacion = computed(() => {
    const servicio = AREAS_ENTREGA[this.servicio()];
    const e = ESTADOS.find((x) => x.id === this.estado());
    return (servicio ? `${servicio}: solo las claves que ese servicio usó o le faltaron en el periodo. ` : '')
      + (e ? `${e.titulo}: ${e.ayuda} ` : '')
      + `El consumo se calcula con ${this.datos().dias} días de entregas y la existencia es la de hoy, sin lo caducado. `
      + 'Lo que faltó solo cuenta si Farmacia lo marcó como "Sin existencia".';
  });

  readonly comparativa = computed<Fila[]>(() => {
    const por = this.comparar();
    const opciones: [string, string][] = por === 'SERVICIO' ? this.servicios : por === 'SUBAREA' ? this.subareas : this.fondos().map((f) => [f, f]);
    const campo = por === 'SERVICIO' ? 'servicio' : por === 'SUBAREA' ? 'subarea' : 'fondo';
    const puesto = this.filtros()[campo];
    return opciones.filter(([id]) => !puesto || id === puesto || (por === 'FONDO' && puesto === TODO_FONSABI && esDelFondo(id, puesto))).map(([id, nombre]) => {
      const lista = analizar(this.datos(), { ...this.filtros(), [campo]: id });
      return { nombre, ...Object.fromEntries(ESTADOS.map((e) => [e.id, contar(lista, e.id)])) };
    });
  });
  readonly seriesComparativa = computed<Serie[]>(() => ESTADOS.filter((e) => !this.estado() || e.id === this.estado()));
  readonly tituloComparativa = computed(() => `${ESTADOS.find((e) => e.id === this.estado())?.titulo ?? 'Cómo está cada'} ${this.estado() ? 'por ' : ''}`
    + { SERVICIO: 'servicio', SUBAREA: 'subárea', FONDO: 'fuente' }[this.comparar()] + ' (claves)');

  private readonly clavesElegidas = computed(() => new Set(this.elegidas().map((c) => c.clave)));
  readonly porFondo = computed<Fila[]>(() => this.sumar(this.datos().existencias
    .filter((e) => this.clavesElegidas().has(e.clave) && (!this.subarea() || e.area === this.subarea()) && (!this.fondo() || esDelFondo(e.fuente, this.fondo())))
    .map((e) => [fondoDe(e.fuente), e.piezas])));
  readonly porServicio = computed<Fila[]>(() => this.sumar(this.datos().consumo
    .filter((c) => this.clavesElegidas().has(c.clave) && (!this.servicio() || c.area === this.servicio()) && (!this.fondo() || esDelFondo(c.fuente, this.fondo())))
    .map((c) => [AREAS_ENTREGA[c.area] ?? c.area, c.piezas])));

  readonly medida = computed(() => MEDIDA[this.estado() || 'DESABASTO']);
  readonly serieMedida = computed<Serie[]>(() => [{ id: this.medida()[0], titulo: this.medida()[2], color: ESTADOS.find((e) => e.id === (this.estado() || 'DESABASTO'))!.color }]);
  readonly mayores = computed(() => this.elegidas() as unknown as Fila[]);

  readonly tituloTabla = computed(() => ['Análisis situacional', ESTADOS.find((e) => e.id === this.estado())?.titulo, AREAS_ENTREGA[this.servicio()],
    SUBAREAS[this.subarea()], this.fondo()].filter(Boolean).join(' · '));
  readonly columnas: Columna[] = [
    { id: 'clave', titulo: 'Clave' }, { id: 'descripcion', titulo: 'Medicamento' }, { id: 'situacion', titulo: 'Situación' },
    { id: 'existencia', titulo: 'Hay hoy (piezas)', numero: true }, { id: 'consumo', titulo: 'Se consumió (piezas)', numero: true },
    { id: 'alcanza', titulo: 'Alcanza para' }, { id: 'veces', titulo: 'Veces que faltó', numero: true, clic: this.pacientes },
    { id: 'pacientes', titulo: 'Pacientes afectados', numero: true }, { id: 'faltaron', titulo: 'Piezas no entregadas', numero: true },
    { id: 'paraRiesgo', titulo: `Faltan para cubrir ${DIAS_RIESGO} días`, numero: true }, { id: 'deMas', titulo: 'De más (arriba de 6 meses)', numero: true },
    { id: 'fondos', titulo: 'Fuente de financiamiento' }, { id: 'servicios', titulo: 'Servicios que lo usan' },
  ];
  readonly filas = computed<Fila[]>(() => {
    const juntar = (pares: [string, string][]) => {
      const m = new Map<string, Set<string>>();
      for (const [clave, v] of pares) m.set(clave, (m.get(clave) ?? new Set()).add(v));
      return (clave: string) => [...(m.get(clave) ?? [])].join(', ');
    };
    const d = this.datos();
    const fondos = juntar([...d.existencias, ...d.consumo].map((x) => [x.clave, fondoDe(x.fuente)]));
    const servicios = juntar([...d.consumo.map((c): [string, string] => [c.clave, AREAS_ENTREGA[c.area] ?? c.area]),
      ...d.faltas.map((f): [string, string] => [f.clave, AREAS_ENTREGA[f.servicio] ?? f.servicio])]);
    return this.elegidas().map((c) => ({ ...c, situacion: ESTADOS.find((e) => e.id === c.estado)!.titulo,
      alcanza: c.cubre === null ? 'Sin consumo' : c.cubre === 1 ? '1 día' : `${c.cubre.toLocaleString('es-MX')} días`,
      fondos: fondos(c.clave), servicios: servicios(c.clave) }));
  });
  readonly columnasPacientes: Columna[] = [
    { id: 'fecha', titulo: 'Fecha' }, { id: 'area', titulo: 'Servicio' }, { id: 'receta', titulo: 'Receta' }, { id: 'paciente', titulo: 'Paciente' },
    { id: 'expediente', titulo: 'Expediente' }, { id: 'piezas', titulo: 'Piezas', numero: true }, { id: 'motivo', titulo: 'Motivo' },
    { id: 'registro', titulo: 'Registró' },
  ];

  constructor() {
    this.consultar();
  }

  cuenta(estado: Estado): number {
    return contar(this.todas(), estado);
  }

  leerGeneral(): string {
    return this.general().map((g) => `${g.titulo} ${g.porcentaje}`).join(', ');
  }

  ver(estado: Estado | ''): void {
    this.estado.set(estado);
    this.detalleTitulo.set('');
  }

  private sumar(pares: [string, number][]): Fila[] {
    const m = new Map<string, number>();
    for (const [e, v] of pares) m.set(e, (m.get(e) ?? 0) + v);
    return [...m].map(([etiqueta, valor]) => ({ etiqueta, valor }));
  }

  consultar(): void {
    if (!this.desde() || !this.hasta() || this.desde() > this.hasta()) {
      this.error.set('Elige un periodo válido: la fecha inicial no puede ser después de la final.');
      return;
    }
    this.error.set('');
    this.cargando.set(true);
    this.detalleTitulo.set('');
    const periodo = { desde: this.desde(), hasta: this.hasta() };
    this.api.get<Situacion>('situacion', periodo).subscribe({
      next: (d) => {
        this.datos.set(d);
        this.consultado = periodo;
        this.periodo.set(periodoTexto(periodo.desde, periodo.hasta));
        // Un fondo recordado que ya no existe dejaría la pantalla vacía sin decir por qué.
        if (this.fondo() && this.fondo() !== TODO_FONSABI && !this.fondos().includes(this.fondo())) this.fondo.set('');
        this.cargando.set(false);
      },
      error: (e) => { this.error.set(e?.error?.mensaje ?? 'No se pudo consultar el reporte.'); this.cargando.set(false); },
    });
  }

  /** A qué pacientes les faltó, cuándo y en qué receta. */
  abrir(fila: Fila): void {
    if (!this.pacientes) return;
    this.detalleTitulo.set(`Pacientes a los que les faltó ${fila['clave']}`);
    this.detalle.set([]);
    this.cargandoDetalle.set(true);
    this.api.get<PacienteDesabasto[]>('pacientes/desabasto', { ...this.consultado, area: this.servicio(), clave: String(fila['clave']) }).subscribe({
      next: (l) => {
        this.detalle.set(l.map((p) => ({ ...p, fecha: fechaHora(p.fecha), area: AREAS_ENTREGA[p.area] ?? p.area })));
        this.cargandoDetalle.set(false);
      },
      error: (e) => { this.error.set(e?.error?.mensaje ?? 'No se pudieron consultar los pacientes.'); this.cargandoDetalle.set(false); },
    });
  }
}
