import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Session } from '../../auth/session';
import { AuditoriaApi, filtroGuardado } from './auditoria-api';
import { AZUL, DORADO, GraficaBarras, Serie, sumarPor } from './grafica-barras';
import { Ambito, Costo, FiltrosInventario, LoteInventario, SIN_TIPO, Unidad, armarInventario, estimar, montoDe, tipoDe } from './inventario';
import { Situacion } from './situacion';
import { Anexo, Columna, Fila, TablaReporte } from './tabla-reporte';
import { VistaGraficas } from './vista-graficas';
import { dia, contadores } from './auditoria-comun';

interface LoteEnEstante {
  area: string; folio: string | null; estante: string | null; clave: string; descripcion: string; lote: string; caducidad: string;
  cantidad: number; unidad: string; fuente: string; responsable: string | null;
}
interface Corte { id: number; corte: string; guardadoEn: string; guardadoPor: string | null }
type Vista = 'CLAVE' | 'LOTE' | 'MONTO' | 'ESTANTE';
/** Días de consumo con que se estima lo que quedará. */
const DIAS_CONSUMO = 90;
const hoy = () => new Date().toLocaleDateString('en-CA');
const AMBITO: Record<Ambito, string> = { GENERAL: 'general', ALMACEN: 'de Almacén', FARMACIA: 'de Farmacia' };

// Inventario para Auditoría: general, de Almacén o de Farmacia, en piezas o en cajas, de hoy o de un día anterior; por clave (clic = sus
// lotes), desglosado por lote, por lote con su monto en pesos (cierre de ejercicio) o el censo por estante con su folio.
@Component({
  selector: 'app-inventario-auditoria',
  imports: [FormsModule, GraficaBarras, TablaReporte, VistaGraficas],
  styleUrls: ['../../almacen/recepcion-almacen/recepcion-comun.css', '../../almacen/despacho/despacho-comun.css', './reportes.css'],
  template: `
    <header class="screen-heading">
      <p class="eyebrow">Auditoría · Solo lectura</p>
      <h1>Inventario {{ nombreAmbito() }}</h1>
      <p>Elige qué inventario ver, en piezas o en cajas, y de qué día: uno anterior, hoy, o uno futuro para estimar cuánto quedaría.
        En el desglose, da clic en una clave para ver sus lotes.</p>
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
          <option value="MONTO">Existencias con monto ($), por lote</option>
          <option value="ESTANTE">Por estante (con folio)</option>
        </select>
        @if (vista() !== 'ESTANTE') {
          @if (vista() !== 'MONTO') {
            <select [ngModel]="unidad()" (ngModelChange)="unidad.set($event)" aria-label="Unidad">
              <option value="PIEZAS">En piezas</option>
              <option value="CAJAS">En cajas</option>
            </select>
          }
          <select [ngModel]="tipo()" (ngModelChange)="tipo.set($event)" aria-label="Tipo de medicamento">
            <option value="">Todos los tipos</option>
            @for (t of tipos(); track t) { <option [value]="t">{{ t }}</option> }
          </select>
        }
      </div>
      <div class="report-filters">
        @if (vista() === 'MONTO') {
          <select [ngModel]="corte()?.id ?? 0" (ngModelChange)="verCorte(+$event)" aria-label="Corte">
            <option [ngValue]="0">Existencia del día que elijas</option>
            @for (c of cortes(); track c.id) { <option [ngValue]="c.id">Corte de año al {{ momento(c.corte) }} (guardado {{ momento(c.guardadoEn) }})</option> }
          </select>
        }
        @if (vista() !== 'ESTANTE' && !corte()) {
          <label>Existencia al <input type="date" [ngModel]="fecha()" (ngModelChange)="cambiarFecha($event)" /></label>
        }
        <input [ngModel]="buscar()" (ngModelChange)="buscar.set($event)" [placeholder]="vista() === 'ESTANTE' ? 'Folio, estante, clave, medicamento o lote' : vista() === 'LOTE' ? 'Clave, medicamento o lote' : 'Clave o medicamento'" />
      </div>
      @if (error()) { <div class="message error">{{ error() }}</div> }
      @if (vista() === 'ESTANTE') {
        <app-vista-graficas>
          <div class="graficas" graficas>
            <app-grafica-barras titulo="Lotes en cada estante" [filas]="graficaEstante()" />
            <app-grafica-barras titulo="Lotes por fuente de financiamiento" [filas]="graficaFuente()" inicial="dona" />
            <app-grafica-barras titulo="Lotes a cargo de cada químico (Farmacia)" [filas]="graficaResponsable()" />
          </div>
          <app-tabla-reporte id="inventario-estantes" [titulo]="'Inventario por estante ' + nombreAmbito()"
            [periodo]="'Al ' + dia(hoyIso)" [columnas]="columnasEstantes" [filas]="filasEstantes()" [resaltar]="sinEstante" [vacio]="cargando() ? 'Cargando…' : 'No hay datos con estos filtros.'" />
        </app-vista-graficas>
      } @else if (futuro()) {
        <div class="message info">Es un <strong>estimado</strong> al {{ dia(fecha()) }}: lo que hay hoy en Almacén y Farmacia, menos lo que se viene consumiendo por día
          (promedio de {{ diasConsumo() }} días). No cuenta lo que llegue en pedidos ni cambios en las recetas.</div>
        <div class="counters-row">
          <span>Claves: <strong>{{ estimados().length }}</strong></span>
          <span>Se acabarían antes de ese día: <strong>{{ seAcaban().length }}</strong></span>
        </div>
        <app-vista-graficas>
          <div class="graficas" graficas>
            <app-grafica-barras titulo="Cómo estarían las claves ese día" [filas]="graficaEstimado()" inicial="dona" />
            <app-grafica-barras titulo="Las que se acabarían y más se consumen (piezas por día)" [filas]="seAcaban()" [series]="seriePorDia" etiqueta="clave" detalle="descripcion" />
            <app-grafica-barras titulo="Lo que caducaría antes de usarse (piezas)" [filas]="filasEstimado()" [series]="serieCaduca" etiqueta="clave" detalle="descripcion" />
          </div>
          <app-tabla-reporte id="inventario-estimado" [titulo]="'Inventario estimado en piezas'" [periodo]="'Al ' + dia(fecha())" [columnas]="columnasEstimado" [filas]="filasEstimado()"
            [vacio]="cargando() ? 'Cargando…' : 'No hay existencia con estos filtros.'" />
        </app-vista-graficas>
      } @else if (vista() === 'MONTO') {
        @if (corte(); as c) {
          <div class="message info"><strong>Corte de año al {{ momento(c.corte) }}</strong> Es lo que había en ese momento y ya no cambia: lo que se movió a esa hora o después
            es del año siguiente. Lo guardó {{ c.guardadoPor ?? 'el sistema, solo,' }} el {{ momento(c.guardadoEn) }}</div>
        } @else {
          <p class="card-help">El corte de año se guarda solo el 31 de diciembre a las 8:00 p. m. y aparece en la lista de arriba.
            @if (puedeGuardar && esTemporada()) {
              Si no aparece, <button type="button" class="link-button" [disabled]="guardando()" (click)="guardarCorte()">{{ guardando() ? 'Guardando…' : 'guárdalo ahora' }}</button>:
              también toma solo lo de antes de las 8:00.
            }
          </p>
        }
        <div class="counters-row">
          <span>Claves: <strong>{{ claves() }}</strong></span>
          <span>Lotes: <strong>{{ filasMonto().length }}</strong></span>
          <span>Monto total: <strong>{{ pesos(montoTotal()) }}</strong></span>
        </div>
        @if (costos() && sinCosto()) {
          <div class="message info"><strong>{{ sinCosto() }} {{ sinCosto() === 1 ? 'lote no tiene' : 'lotes no tienen' }} costo en Intelisis</strong> y no {{ sinCosto() === 1 ? 'está' : 'están' }} en el monto total: en la tabla dicen "Sin costo".</div>
        }
        <app-tabla-reporte id="inventario-monto" [titulo]="'Inventario de existencias ' + nombreAmbito() + (tipo() ? ' · ' + tipo() : '')" [periodo]="'Al ' + (corte() ? momento(corte()!.corte) : dia(consultada()))" [columnas]="columnasMonto()"
          [filas]="costos() && !cargando() ? filasMonto() : []" [vacio]="cargando() || (!costos() && !error()) ? 'Cargando…' : 'No hay datos con estos filtros.'" />
        <p class="card-help">Almacén va en cajas y Farmacia en piezas, cada una con su costo. El costo es el promedio que Intelisis {{ corte() ? 'tenía cuando se guardó el corte' : 'tiene en este momento' }}, el mismo de las hojas de baja.
          Lo que Almacén ya despachó y Farmacia no ha recibido no aparece en ninguna de las dos.</p>
      } @else {
        <div class="counters-row">
          <span>Claves: <strong>{{ claves() }}</strong></span>
          <span>Lotes: <strong>{{ lotesEnTotal() }}</strong></span>
          <span>Total: <strong>{{ total().toLocaleString('es-MX') }}</strong> {{ unidadTexto() }}</span>
          </div>
        @if (sinConvertir().length) {
          <details class="message info sin-convertir">
            <summary><strong>{{ sinConvertir().length }} {{ sinConvertir().length === 1 ? 'clave no está' : 'claves no están' }} en el total.</strong> Ver cuáles y por qué</summary>
            <p>Almacén las cuenta en cajas y el catálogo no dice cuántas piezas trae cada caja, así que no se pueden pasar a {{ unidadTexto() }}. Se arregla poniendo
              las piezas por caja de cada una; mientras, puedes verlas en Inventario de Almacén, en cajas.</p>
            <ul>@for (r of sinConvertir(); track r.clave + r.lote) { <li>{{ r.clave }} · {{ r.descripcion }}</li> }</ul>
          </details>
        }
        <app-vista-graficas>
          <div class="graficas" graficas>
            @if (ambito() === 'GENERAL') { <app-grafica-barras [titulo]="'Dónde está (' + unidadTexto() + ')'" [filas]="graficaArea()" inicial="dona" /> }
            <app-grafica-barras [titulo]="'Por tipo de medicamento (' + unidadTexto() + ')'" [filas]="graficaTipo()" inicial="dona" />
            <app-grafica-barras [titulo]="'Las claves con más existencia (' + unidadTexto() + ')'" [filas]="porClave()" [series]="series()" etiqueta="clave" detalle="descripcion" />
          </div>
          @if (vista() === 'CLAVE') {
            <label class="con-lotes"><input type="checkbox" [ngModel]="conLotes()" (ngModelChange)="conLotes.set($event)" /> Al descargar, incluir también los lotes de cada clave (en el Excel van en otra hoja)</label>
          }
          <app-tabla-reporte [id]="'inventario-' + vista() + '-' + ambito()" [titulo]="titulo()" [periodo]="'Al ' + dia(consultada())" [columnas]="columnas()" [filas]="filas()" [anexos]="anexos()"
            [clicable]="vista() === 'CLAVE'" (elegir)="elegida.set($any($event)['clave'])" [vacio]="cargando() ? 'Cargando…' : 'No hay existencia con estos filtros.'" />
          @if (vista() === 'CLAVE' && elegida()) {
            <p class="drill"><strong>Lotes de {{ elegida() }}</strong> <button type="button" class="link-button" (click)="elegida.set('')">Cerrar</button></p>
            <app-tabla-reporte id="inventario-lotes-clave" [titulo]="'Lotes de ' + elegida() + ' · inventario ' + nombreAmbito()" [periodo]="'Al ' + dia(consultada())" [columnas]="columnasDe('LOTE')" [filas]="lotesElegida()" />
          }
        </app-vista-graficas>
      }
    </section>
  `,
  styles: [contadores, `.con-lotes { display: flex; gap: 8px; align-items: center; margin-bottom: 10px; font-size: 13px; } .sin-convertir { display: block; } .sin-convertir summary { cursor: pointer; }
    .sin-convertir p { margin: 8px 0; } .sin-convertir ul { max-height: 180px; margin: 0; overflow: auto; font-size: 12.5px; }`],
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
  private readonly renglones = computed(() => armarInventario(this.datos(), this.filtros(), this.vista() === 'LOTE' || this.vista() === 'MONTO'));
  readonly tipos = computed(() => [...new Set(this.datos().map(tipoDe))].sort((a, b) => Number(a === SIN_TIPO) - Number(b === SIN_TIPO) || a.localeCompare(b)));
  readonly claves = computed(() => new Set(this.renglones().map((r) => r.clave)).size);
  readonly lotesEnTotal = computed(() => this.renglones().reduce((t, r) => t + r.lotes, 0));
  readonly total = computed(() => Math.round(this.renglones().reduce((t, r) => t + (r.total ?? 0), 0) * 10) / 10);
  readonly sinConvertir = computed(() => armarInventario(this.datos(), this.filtros(), false).filter((r) => r.total === null));

  // Las gráficas llevan lo mismo que el total: sin las claves que no se pueden convertir completas.
  private readonly convertidos = computed(() => this.renglones().filter((r) => r.total !== null));
  readonly porClave = computed(() => armarInventario(this.datos(), this.filtros(), false).filter((r) => r.total !== null) as unknown as Fila[]);
  readonly series = computed<Serie[]>(() => [{ id: 'almacen', titulo: 'Almacén', color: DORADO }, { id: 'farmacia', titulo: 'Farmacia', color: AZUL }]
    .filter((s) => this.ambito() === 'GENERAL' || s.id === this.ambito().toLowerCase()));
  readonly graficaTipo = computed(() => sumarPor(this.convertidos(), (r) => r.tipo, (r) => r.total ?? 0));
  readonly graficaArea = computed<Fila[]>(() => [{ etiqueta: 'Almacén', valor: this.convertidos().reduce((t, r) => t + (r.almacen ?? 0), 0), color: DORADO },
    { etiqueta: 'Farmacia', valor: this.convertidos().reduce((t, r) => t + (r.farmacia ?? 0), 0), color: AZUL }]);

  readonly conLotes = filtroGuardado('inventario', 'conLotes', true);
  readonly anexos = computed<Anexo[]>(() => (this.vista() !== 'CLAVE' || !this.conLotes() ? []
    : [{ titulo: 'Lotes de cada clave', columnas: this.columnasDe('LOTE'), filas: this.aFilas(armarInventario(this.datos(), this.filtros(), true)) }]));

  // ---------- Con monto ----------
  private readonly costosHoy = signal<Map<string, Costo> | null>(null);
  private readonly costosCorte = signal<Map<string, Costo> | null>(null);
  readonly costos = computed(() => (this.corte() ? this.costosCorte() : this.costosHoy()));
  readonly cortes = signal<Corte[]>([]);
  readonly corte = signal<Corte | null>(null);
  readonly guardando = signal(false);
  readonly puedeGuardar = !inject(Session).usuarioActual()?.puesto?.startsWith('AUXILIAR_');
  /** Del 31 de diciembre a las 8:00 p. m. al fin de enero (el servidor también lo revisa). */
  readonly esTemporada = () => { const d = new Date(); return d.getMonth() === 0 || (d.getMonth() === 11 && d.getDate() === 31 && d.getHours() >= 20); };
  readonly momento = (f: string) => new Date(f).toLocaleString('es-MX', { day: '2-digit', month: '2-digit', year: 'numeric', hour: 'numeric', minute: '2-digit', hour12: true });
  readonly pesos = (n: number) => n.toLocaleString('es-MX', { style: 'currency', currency: 'MXN' });
  private readonly conMonto = computed(() => this.renglones().map((r) => ({ ...r, monto: montoDe(r, this.costos()?.get(r.clave)) })));
  readonly montoTotal = computed(() => this.conMonto().reduce((t, r) => t + (r.monto ?? 0), 0));
  readonly sinCosto = computed(() => this.conMonto().filter((r) => r.monto === null).length);
  readonly filasMonto = computed<Fila[]>(() => this.conMonto().map((r) => {
    const c = this.costos()?.get(r.clave);
    return { ...r, caducidad: dia(r.caducidad), costoCaja: c?.caja || 'Sin costo', costoPieza: c?.pieza || 'Sin costo', monto: r.monto ?? 'Sin costo' };
  }));
  readonly columnasMonto = computed<Columna[]>(() => {
    const almacen = this.ambito() !== 'FARMACIA', farmacia = this.ambito() !== 'ALMACEN';
    return [
      { id: 'clave', titulo: 'Clave' }, { id: 'completa', titulo: 'Descripción' }, { id: 'lote', titulo: 'Lote' }, { id: 'caducidad', titulo: 'Caducidad' },
      { id: 'fuente', titulo: 'Fuente de financiamiento' },
      ...(almacen ? [{ id: 'cajas', titulo: 'Almacén (cajas)', numero: true }] : []),
      ...(farmacia ? [{ id: 'piezas', titulo: 'Farmacia (piezas)', numero: true }] : []),
      ...(almacen ? [{ id: 'costoCaja', titulo: 'Costo por caja ($)', moneda: true, oculta: true }] : []),
      ...(farmacia ? [{ id: 'costoPieza', titulo: 'Costo por pieza ($)', moneda: true, oculta: true }] : []),
      { id: 'monto', titulo: 'Monto ($)', numero: true, moneda: true },
    ];
  });

  // ---------- Día futuro ----------
  readonly futuro = computed(() => !this.corte() && this.fecha() > this.hoyIso);
  private readonly situacion = signal<Situacion | null>(null);
  readonly diasConsumo = computed(() => this.situacion()?.dias ?? 0);
  readonly estimados = computed(() => {
    const s = this.situacion();
    if (!s || !this.futuro()) return [];
    const porDia = new Map<string, number>();
    for (const c of s.consumo) porDia.set(c.clave, (porDia.get(c.clave) ?? 0) + c.piezas / s.dias);
    return estimar(this.datos(), porDia, this.hoyIso, this.fecha(), this.filtros());
  });
  readonly filasEstimado = computed<Fila[]>(() => this.estimados().map((e) => ({ ...e, seAcaba: dia(e.seAcaba) })));
  readonly seAcaban = computed(() => this.filasEstimado().filter((f) => f['seAcaba']));
  readonly graficaEstimado = computed(() => sumarPor(this.estimados(), (e) => (e.seAcaba ? 'Se acabarían' : !e.porDia ? 'Sin consumo' : 'Todavía habría')));
  readonly seriePorDia: Serie[] = [{ id: 'porDia', titulo: 'Piezas por día' }];
  readonly serieCaduca: Serie[] = [{ id: 'seCaduca', titulo: 'Piezas que caducarían', color: DORADO }];
  readonly columnasEstimado: Columna[] = [
    { id: 'clave', titulo: 'Clave' }, { id: 'descripcion', titulo: 'Medicamento' }, { id: 'hoy', titulo: 'Hay hoy', numero: true },
    { id: 'porDia', titulo: 'Se consume por día', numero: true }, { id: 'seCaduca', titulo: 'Caducaría sin usarse', numero: true },
    { id: 'quedarian', titulo: 'Quedarían', numero: true }, { id: 'seAcaba', titulo: 'Se acabaría el' }, { id: 'tipo', titulo: 'Tipo', oculta: true },
  ];

  // ---------- Por estante ----------
  readonly graficaEstante = computed(() => sumarPor(this.filasEstantes(), (f) => `${f['folio'] ? f['folio'] + ' · ' : ''}${f['estante'] ?? 'Sin estante'}`));
  readonly graficaFuente = computed(() => sumarPor(this.filasEstantes(), (f) => String(f['fuente'])));
  readonly graficaResponsable = computed(() => sumarPor(this.filasEstantes().filter((f) => f['area'] === 'Farmacia'), (f) => String(f['responsable'] ?? 'Sin responsable')));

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
    if (this.corte()) {
      this.corte.set(null);
      this.datos.set([]);
    }
    this.elegida.set('');
    if (vista === 'ESTANTE') {
      if (!this.estantes().length) this.cargarEstantes();
    } else if (!this.datos().length || vista === 'MONTO') this.cargar();
  }

  cambiarFecha(fecha: string): void {
    this.fecha.set(fecha || this.hoyIso);
    this.elegida.set('');
    this.cargar();
  }

  /** 0 = sin corte: la existencia del día elegido. */
  verCorte(id: number): void {
    this.corte.set(this.cortes().find((c) => c.id === id) ?? null);
    this.costosCorte.set(null);
    this.datos.set([]);
    if (!this.corte()) return this.cargar();
    this.error.set('');
    this.cargando.set(true);
    this.api.get<{ lotes: LoteInventario[]; costos: Costo[] }>(`inventario/cortes/${id}`).subscribe({
      next: (d) => {
        if (this.corte()?.id !== id) return;
        this.datos.set(d.lotes);
        this.costosCorte.set(new Map(d.costos.map((c) => [c.clave, c])));
        this.cargando.set(false);
      },
      error: (e) => { this.error.set(e?.error?.mensaje ?? 'No se pudo abrir el corte.'); this.cargando.set(false); },
    });
  }

  guardarCorte(): void {
    this.error.set('');
    this.guardando.set(true);
    this.api.enviar<Corte>('POST', 'inventario/cortes', {}).subscribe({
      next: (c) => { this.guardando.set(false); this.cortes.update((l) => [c, ...l]); this.verCorte(c.id); },
      error: (e) => { this.guardando.set(false); this.error.set(e?.error?.mensaje ?? 'No se pudo guardar el corte.'); },
    });
  }

  private cargar(): void {
    const fecha = this.fecha();
    this.cargando.set(true);
    this.error.set('');
    if (this.futuro() && !this.situacion()) {
      const desde = new Date();
      desde.setDate(desde.getDate() - DIAS_CONSUMO);
      this.api.get<Situacion>('situacion', { desde: desde.toLocaleDateString('en-CA'), hasta: this.hoyIso }).subscribe({
        next: (s) => this.situacion.set(s),
        error: () => this.error.set('No se pudo consultar el consumo para estimar.'),
      });
    }
    if (this.vista() === 'MONTO') this.api.get<Corte[]>('inventario/cortes').subscribe({ next: (l) => this.cortes.set(l), error: () => {} });
    if (this.vista() === 'MONTO' && !this.costosHoy()) {
      const sinCostos = 'Intelisis no respondió, así que no hay costos. Vuelve a elegir la vista en unos minutos.';
      this.api.get<Costo[]>('inventario/costos', {}).subscribe({
        next: (l) => { if (l.length) this.costosHoy.set(new Map(l.map((c) => [c.clave, c]))); else this.error.set(sinCostos); },
        error: () => this.error.set(sinCostos),
      });
    }
    // Un día futuro se estima con lo que hay hoy.
    this.api.get<LoteInventario[]>('inventario', { dia: fecha > this.hoyIso ? this.hoyIso : fecha }).subscribe({
      next: (l) => {
        // Si se cambió de día mientras cargaba, esta respuesta ya no es la que se pidió.
        if (fecha !== this.fecha() || this.corte()) return;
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
