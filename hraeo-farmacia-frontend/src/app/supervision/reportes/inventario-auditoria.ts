import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AuditoriaApi, filtroGuardado } from './auditoria-api';
import { AZUL, DORADO, GraficaBarras, Serie, sumarPor } from './grafica-barras';
import { Ambito, FiltrosInventario, LoteInventario, SIN_TIPO, Unidad, armarInventario, tipoDe } from './inventario';
import { Columna, Fila, TablaReporte } from './tabla-reporte';
import { VistaGraficas } from './vista-graficas';
import { dia, contadores } from './auditoria-comun';

interface LoteEnEstante {
  area: string; folio: string | null; estante: string | null; clave: string; descripcion: string; lote: string; caducidad: string;
  cantidad: number; unidad: string; fuente: string; responsable: string | null;
}
type Vista = 'CLAVE' | 'LOTE' | 'ESTANTE';
const hoy = () => new Date().toLocaleDateString('en-CA');
const AMBITO: Record<Ambito, string> = { GENERAL: 'general', ALMACEN: 'de Almacén', FARMACIA: 'de Farmacia' };

// Inventario para Auditoría: general, de Almacén o de Farmacia, en piezas o en cajas, de hoy o de un día anterior; por clave (clic = sus
// lotes), desglosado por lote o el censo por estante con su folio. El formato de la química sigue pendiente.
@Component({
  selector: 'app-inventario-auditoria',
  imports: [FormsModule, GraficaBarras, TablaReporte, VistaGraficas],
  styleUrls: ['../../almacen/recepcion-almacen/recepcion-comun.css', '../../almacen/despacho/despacho-comun.css', './reportes.css'],
  template: `
    <header class="screen-heading">
      <p class="eyebrow">Auditoría · Solo lectura</p>
      <h1>Inventario {{ nombreAmbito() }}</h1>
      <p>Elige qué inventario ver, en piezas o en cajas, y de qué día. En el desglose, da clic en una clave para ver sus lotes.</p>
    </header>
    <section class="card">
      <div class="report-filters">
        <select [ngModel]="ambito()" (ngModelChange)="cambiarAmbito($event)" aria-label="Qué inventario">
          <option value="GENERAL">Inventario general (Almacén y Farmacia)</option>
          <option value="ALMACEN">Inventario de Almacén</option>
          <option value="FARMACIA">Inventario de Farmacia</option>
        </select>
        <select [ngModel]="vista()" (ngModelChange)="cambiarVista($event)" aria-label="Cómo verlo">
          <option value="CLAVE">Total por clave</option>
          <option value="LOTE">Desglosado por lote</option>
          <option value="ESTANTE">Por estante (con folio)</option>
        </select>
        @if (vista() !== 'ESTANTE') {
          <select [ngModel]="unidad()" (ngModelChange)="unidad.set($event)" aria-label="Unidad">
            <option value="PIEZAS">En piezas</option>
            <option value="CAJAS">En cajas</option>
          </select>
          <select [ngModel]="tipo()" (ngModelChange)="tipo.set($event)" aria-label="Tipo de medicamento">
            <option value="">Todos los tipos</option>
            @for (t of tipos(); track t) { <option [value]="t">{{ t }}</option> }
          </select>
        }
      </div>
      <div class="report-filters">
        @if (vista() !== 'ESTANTE') {
          <label>Existencia al <input type="date" [max]="hoyIso" [ngModel]="fecha()" (ngModelChange)="cambiarFecha($event)" /></label>
        }
        <input [ngModel]="buscar()" (ngModelChange)="buscar.set($event)" [placeholder]="vista() === 'ESTANTE' ? 'Folio, estante, clave, medicamento o lote' : vista() === 'LOTE' ? 'Clave, medicamento o lote' : 'Clave o medicamento'" />
      </div>
      @if (error()) { <div class="message error">{{ error() }}</div> }
      @if (vista() === 'ESTANTE') {
        <app-tabla-reporte id="inventario-estantes" [titulo]="'Inventario por estante ' + nombreAmbito()"
          [periodo]="'Al ' + dia(hoyIso)" [columnas]="columnasEstantes" [filas]="filasEstantes()" [resaltar]="sinEstante" [vacio]="cargando() ? 'Cargando…' : 'No hay datos con estos filtros.'" />
      } @else {
        <div class="counters-row">
          <span>Claves: <strong>{{ claves() }}</strong></span>
          <span>Lotes: <strong>{{ lotesEnTotal() }}</strong></span>
          <span>Total: <strong>{{ total().toLocaleString('es-MX') }}</strong> {{ unidadTexto() }}</span>
          @if (sinConvertir()) { <span>Sin convertir: <strong>{{ sinConvertir() }}</strong> (falta saber cuántas piezas trae la caja; no están en el total)</span> }
        </div>
        <app-vista-graficas>
          <div class="graficas" graficas>
            @if (ambito() === 'GENERAL') { <app-grafica-barras [titulo]="'Dónde está (' + unidadTexto() + ')'" [filas]="graficaArea()" inicial="dona" /> }
            <app-grafica-barras [titulo]="'Por tipo de medicamento (' + unidadTexto() + ')'" [filas]="graficaTipo()" inicial="dona" />
            <app-grafica-barras [titulo]="'Las claves con más existencia (' + unidadTexto() + ')'" [filas]="porClave()" [series]="series()" etiqueta="clave" detalle="descripcion" />
          </div>
          <app-tabla-reporte [id]="'inventario-' + vista() + '-' + ambito()" [titulo]="titulo()" [periodo]="'Al ' + dia(consultada())" [columnas]="columnas()" [filas]="filas()"
            [clicable]="vista() === 'CLAVE'" (elegir)="elegida.set($any($event)['clave'])" [vacio]="cargando() ? 'Cargando…' : 'No hay existencia con estos filtros.'" />
          @if (vista() === 'CLAVE' && elegida()) {
            <p class="drill"><strong>Lotes de {{ elegida() }}</strong> <button type="button" class="link-button" (click)="elegida.set('')">Cerrar</button></p>
            <app-tabla-reporte id="inventario-lotes-clave" [titulo]="'Lotes de ' + elegida() + ' · inventario ' + nombreAmbito()" [periodo]="'Al ' + dia(consultada())" [columnas]="columnasDe('LOTE')" [filas]="lotesElegida()" />
          }
        </app-vista-graficas>
      }
    </section>
  `,
  styles: [contadores],
})
export class InventarioAuditoria {
  private readonly api = inject(AuditoriaApi);
  readonly dia = dia;
  readonly hoyIso = hoy();
  readonly ambito = filtroGuardado<Ambito>('inventario', 'ambito', 'GENERAL');
  readonly vista = filtroGuardado<Vista>('inventario', 'vista', 'CLAVE');
  readonly unidad = filtroGuardado<Unidad>('inventario', 'unidad', 'PIEZAS');
  readonly tipo = signal('');
  readonly fecha = signal(this.hoyIso);
  // El día de los datos que se ven (cambia hasta que llega la respuesta).
  readonly consultada = signal(this.hoyIso);
  readonly buscar = signal('');
  readonly elegida = signal('');
  readonly datos = signal<LoteInventario[]>([]);
  readonly estantes = signal<LoteEnEstante[]>([]);
  readonly cargando = signal(false);
  readonly error = signal('');
  readonly sinEstante = (f: Fila) => !f['estante'];

  readonly nombreAmbito = computed(() => AMBITO[this.ambito()]);
  readonly unidadTexto = computed(() => (this.unidad() === 'CAJAS' ? 'cajas' : 'piezas'));
  readonly titulo = computed(() => `Inventario ${this.nombreAmbito()} en ${this.unidadTexto()}${this.tipo() ? ' · ' + this.tipo() : ''}${this.vista() === 'LOTE' ? ' · por lote' : ''}`);
  private readonly filtros = computed<FiltrosInventario>(() => ({ ambito: this.ambito(), unidad: this.unidad(), tipo: this.tipo(), buscar: this.buscar() }));
  private readonly renglones = computed(() => armarInventario(this.datos(), this.filtros(), this.vista() === 'LOTE'));
  readonly tipos = computed(() => [...new Set(this.datos().map(tipoDe))].sort((a, b) => Number(a === SIN_TIPO) - Number(b === SIN_TIPO) || a.localeCompare(b)));
  readonly claves = computed(() => new Set(this.renglones().map((r) => r.clave)).size);
  readonly lotesEnTotal = computed(() => this.renglones().reduce((t, r) => t + r.lotes, 0));
  readonly total = computed(() => Math.round(this.renglones().reduce((t, r) => t + (r.total ?? 0), 0) * 10) / 10);
  readonly sinConvertir = computed(() => this.renglones().filter((r) => r.total === null).length);

  // Las gráficas llevan lo mismo que el total: sin las claves que no se pueden convertir completas.
  private readonly convertidos = computed(() => this.renglones().filter((r) => r.total !== null));
  readonly porClave = computed(() => armarInventario(this.datos(), this.filtros(), false).filter((r) => r.total !== null) as unknown as Fila[]);
  readonly series = computed<Serie[]>(() => [{ id: 'almacen', titulo: 'Almacén', color: DORADO }, { id: 'farmacia', titulo: 'Farmacia', color: AZUL }]
    .filter((s) => this.ambito() === 'GENERAL' || s.id === this.ambito().toLowerCase()));
  readonly graficaTipo = computed(() => sumarPor(this.convertidos(), (r) => r.tipo, (r) => r.total ?? 0));
  readonly graficaArea = computed<Fila[]>(() => [{ etiqueta: 'Almacén', valor: this.convertidos().reduce((t, r) => t + (r.almacen ?? 0), 0), color: DORADO },
    { etiqueta: 'Farmacia', valor: this.convertidos().reduce((t, r) => t + (r.farmacia ?? 0), 0), color: AZUL }]);

  readonly columnas = computed(() => this.columnasDe(this.vista()));
  readonly filas = computed(() => this.aFilas(this.renglones()));
  readonly lotesElegida = computed(() => this.aFilas(armarInventario(this.datos().filter((l) => l.clave === this.elegida()), { ...this.filtros(), buscar: '' }, true)));
  readonly columnasEstantes: Columna[] = [
    { id: 'folio', titulo: 'Folio' }, { id: 'estante', titulo: 'Estante' }, { id: 'area', titulo: 'Área' }, { id: 'clave', titulo: 'Clave' }, { id: 'descripcion', titulo: 'Medicamento' },
    { id: 'lote', titulo: 'Lote' }, { id: 'caducidad', titulo: 'Caducidad' }, { id: 'existencia', titulo: 'Existencia' },
    { id: 'fuente', titulo: 'Fuente' }, { id: 'responsable', titulo: 'Responsable' },
  ];
  // Cajas y piezas no se suman: la existencia de cada renglón lleva su unidad.
  readonly filasEstantes = computed<Fila[]>(() => {
    const t = this.buscar().trim().toLowerCase();
    return this.estantes().filter((l) => (this.ambito() === 'GENERAL' || l.area === this.ambito())
      && (!t || `${l.folio ?? ''} ${l.estante ?? ''} ${l.clave} ${l.descripcion} ${l.lote}`.toLowerCase().includes(t)))
      .map((l) => ({ ...l, area: l.area === 'ALMACEN' ? 'Almacén' : 'Farmacia', caducidad: dia(l.caducidad), existencia: `${l.cantidad.toLocaleString('es-MX')} ${l.unidad}` }));
  });

  constructor() {
    if (this.vista() === 'ESTANTE') this.cargarEstantes();
    else this.cargar();
  }

  columnasDe(vista: Vista): Columna[] {
    const u = this.unidadTexto();
    const general = this.ambito() === 'GENERAL';
    return [
      { id: 'clave', titulo: 'Clave' }, { id: 'descripcion', titulo: 'Medicamento' },
      ...(vista === 'LOTE' ? [{ id: 'lote', titulo: 'Lote' }, { id: 'caducidad', titulo: 'Caducidad' }, { id: 'fuente', titulo: 'Fuente' }] : [{ id: 'lotes', titulo: 'Lotes', numero: true }]),
      ...(general ? [{ id: 'almacen', titulo: `Almacén (${u})`, numero: true }, { id: 'farmacia', titulo: `Farmacia (${u})`, numero: true }] : []),
      { id: 'total', titulo: `Total de ${u}`, numero: true },
      { id: 'tipo', titulo: 'Tipo', oculta: true },
    ];
  }

  /** Lo que no se puede convertir va con texto, no como cero. */
  private aFilas(lista: ReturnType<typeof armarInventario>): Fila[] {
    const n = (v: number | null) => v ?? 'Falta piezas por caja';
    return lista.map((r) => ({ ...r, caducidad: dia(r.caducidad), almacen: n(r.almacen), farmacia: n(r.farmacia), total: n(r.total) }));
  }

  cambiarAmbito(ambito: Ambito): void {
    this.ambito.set(ambito);
    // Cada área en la unidad en que cuenta; se puede cambiar.
    this.unidad.set(ambito === 'ALMACEN' ? 'CAJAS' : 'PIEZAS');
  }

  cambiarVista(vista: Vista): void {
    this.vista.set(vista);
    this.elegida.set('');
    if (vista === 'ESTANTE') {
      if (!this.estantes().length) this.cargarEstantes();
    } else if (!this.datos().length) this.cargar();
  }

  cambiarFecha(fecha: string): void {
    this.fecha.set(fecha && fecha <= this.hoyIso ? fecha : this.hoyIso);
    this.cargar();
  }

  private cargar(): void {
    const fecha = this.fecha();
    this.cargando.set(true);
    this.error.set('');
    this.api.get<LoteInventario[]>('inventario', { dia: fecha }).subscribe({
      next: (l) => {
        // Si se cambió de día mientras cargaba, esta respuesta ya no es la que se pidió.
        if (fecha !== this.fecha()) return;
        this.datos.set(l);
        this.consultada.set(fecha);
        this.cargando.set(false);
      },
      error: (e) => { this.error.set(e?.error?.mensaje ?? 'No se pudo cargar el inventario.'); this.cargando.set(false); },
    });
  }

  private cargarEstantes(): void {
    this.cargando.set(true);
    this.error.set('');
    this.api.get<LoteEnEstante[]>('inventario-estantes').subscribe({
      next: (l) => { this.estantes.set(l); this.cargando.set(false); },
      error: () => { this.error.set('No se pudo cargar el inventario por estante.'); this.cargando.set(false); },
    });
  }
}
