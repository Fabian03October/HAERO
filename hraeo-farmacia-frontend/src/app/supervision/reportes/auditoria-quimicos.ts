import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AuditoriaApi, mesActual, periodoTexto } from './auditoria-api';
import { Columna, Fila, TablaReporte } from './tabla-reporte';
import { ConteoRegistrado, ResponsablesApi } from '../../farmacia/responsables/responsables-api';

const fechaHora = (f: string | null) => (f ? new Date(f).toLocaleString('es-MX', { dateStyle: 'short', timeStyle: 'short' }) : null);
const dia = (f: string | null) => (f ? f.slice(0, 10).split('-').reverse().join('/') : null);
const estilos = ['../../almacen/recepcion-almacen/recepcion-comun.css', '../../almacen/despacho/despacho-comun.css', './reportes.css'];
const contadores = `.counters-row { display: flex; flex-wrap: wrap; gap: 18px; margin: 0 0 12px; font-size: 13px; color: #6f6c68; }
  .drill { margin: 8px 0; font-size: 13px; }`;

interface ErroresQuimico { usuarioId: number; usuario: string; surtidos: number; errores: number; irregularidades: number; porcentaje: number; porTipo: Record<string, number>; alerta: boolean }
interface Caso { fecha: string; usuario: string; categoria: string; tipo: string; clave: string | null; lote: string | null; motivo: string | null; folio: string | null }

// Errores por químico: cuántas veces se equivocó cada uno contra lo que surtió; clic = sus casos.
@Component({
  selector: 'app-errores-quimicos',
  imports: [FormsModule, TablaReporte],
  styleUrls: estilos,
  template: `
    <header class="screen-heading">
      <p class="eyebrow">Auditoría · Solo lectura</p>
      <h1>Errores por químico</h1>
      <p><strong>Errores</strong>: lo que se hizo mal y se tuvo que corregir: devoluciones o cancelaciones por error (se le cuentan a quien
        surtió, aunque las corrigiera otra persona) y correcciones de lote. <strong>Irregularidades</strong>: lo capturado en un día distinto al
        que pasó (surtidos capturados después, bajas y hojas de baja de otro día). Se marca a quien llega a 5 errores en el periodo.
        Da clic en una persona para ver cada caso.</p>
    </header>
    <section class="card">
      <div class="report-filters">
        <label>Desde <input type="date" [ngModel]="desde()" (ngModelChange)="desde.set($event)" /></label>
        <label>hasta <input type="date" [ngModel]="hasta()" (ngModelChange)="hasta.set($event)" /></label>
        <button type="button" class="export-button" (click)="consultar()">Consultar</button>
      </div>
      @if (error()) { <div class="message error">{{ error() }}</div> }
      <app-tabla-reporte id="errores-quimicos" titulo="Errores por químico" [periodo]="periodo()" [columnas]="columnas" [filas]="filas()"
        [clicable]="true" [resaltar]="marcar" (elegir)="verCasos($event)" vacio="Nadie surtió ni tuvo errores en este periodo." />
      @if (elegido()) {
        <p class="drill"><strong>Casos de {{ elegido() }}</strong> <button type="button" class="link-button" (click)="elegido.set('')">Cerrar</button></p>
        <app-tabla-reporte id="errores-casos" [titulo]="'Errores e irregularidades de ' + elegido()" [periodo]="periodo()" [columnas]="columnasCasos"
          [filas]="filasCasos()" vacio="Sin errores ni irregularidades." />
      }
    </section>
  `,
  styles: [contadores],
})
export class ErroresQuimicos {
  private readonly api = inject(AuditoriaApi);
  readonly desde = signal(mesActual().desde);
  readonly hasta = signal(mesActual().hasta);
  readonly datos = signal<ErroresQuimico[]>([]);
  readonly casos = signal<Caso[]>([]);
  readonly elegido = signal('');
  readonly error = signal('');
  readonly periodo = signal('');
  readonly marcar = (f: Fila) => f['alerta'] === 'Sí';
  readonly columnas: Columna[] = [
    { id: 'usuario', titulo: 'Químico' }, { id: 'surtidos', titulo: 'Surtidos', numero: true }, { id: 'errores', titulo: 'Errores', numero: true },
    { id: 'porcentaje', titulo: '% de error' }, { id: 'irregularidades', titulo: 'Irregularidades', numero: true },
    { id: 'detalle', titulo: 'De qué tipo' }, { id: 'alerta', titulo: 'Alerta' },
  ];
  readonly columnasCasos: Columna[] = [
    { id: 'fecha', titulo: 'Cuándo' }, { id: 'categoria', titulo: 'Error o irregularidad' }, { id: 'tipo', titulo: 'Qué pasó' },
    { id: 'clave', titulo: 'Clave' }, { id: 'lote', titulo: 'Lote' }, { id: 'motivo', titulo: 'Motivo' }, { id: 'folio', titulo: 'Folio' },
  ];
  readonly filas = computed<Fila[]>(() => this.datos().map((q) => ({
    usuarioId: q.usuarioId, usuario: q.usuario, surtidos: q.surtidos, errores: q.errores, irregularidades: q.irregularidades,
    porcentaje: `${q.porcentaje} %`, detalle: Object.entries(q.porTipo).map(([t, n]) => `${t}: ${n}`).join(' · ') || null,
    alerta: q.alerta ? 'Sí' : null,
  })));
  readonly filasCasos = computed<Fila[]>(() => this.casos().map((c) => ({
    ...c, fecha: fechaHora(c.fecha), categoria: c.categoria === 'ERROR' ? 'Error' : 'Irregularidad',
  })));

  constructor() {
    this.consultar();
  }

  consultar(): void {
    this.error.set('');
    this.elegido.set('');
    this.api.get<ErroresQuimico[]>('errores', { desde: this.desde(), hasta: this.hasta() }).subscribe({
      next: (l) => { this.datos.set(l); this.periodo.set(periodoTexto(this.desde(), this.hasta())); },
      error: (e) => this.error.set(e?.error?.mensaje ?? 'No se pudo consultar.'),
    });
  }

  verCasos(f: Fila): void {
    this.elegido.set(String(f['usuario']));
    this.api.get<Caso[]>('errores/casos', { desde: this.desde(), hasta: this.hasta(), usuario: String(f['usuarioId']) })
      .subscribe({ next: (l) => this.casos.set(l), error: (e) => this.error.set(e?.error?.mensaje ?? 'No se pudieron consultar los casos.') });
  }
}

interface Alerta { gravedad: string; tipo: string; titulo: string; detalle: string; quien: string | null; clave: string | null; lote: string | null; folio: string | null; fecha: string | null }

// Alertas de auditoría: el químico con muchos errores y cada punto de la cadena del medicamento que no se cumplió.
@Component({
  selector: 'app-alertas-auditoria',
  imports: [FormsModule, TablaReporte],
  styleUrls: estilos,
  template: `
    <header class="screen-heading">
      <p class="eyebrow">Auditoría · Solo lectura</p>
      <h1>Alertas de auditoría</h1>
      <p>Lo que hay que revisar hoy (últimos 30 días): químicos con 5 errores o más, lotes caducados que se surtieron, caducos o dañados
        sin mandar a Almacén, actas sin recibir, sin firmar o con piezas de menos, despachos con cajas de menos o sin vale firmado,
        claves con muchas devoluciones (posible mal uso), conteos que no cuadran con el sistema (el químico no lo ve), extravíos,
        préstamos vencidos y químicos que no han entrado al sistema (2 días hábiles en matutino y vespertino; 7 días en diurno).</p>
    </header>
    <div class="counters-row">
      <span>Alertas: <strong>{{ datos().length }}</strong></span>
      <span>Graves: <strong>{{ graves() }}</strong></span>
      @for (t of porTipo(); track t[0]) { <span>{{ t[0] }}: <strong>{{ t[1] }}</strong></span> }
    </div>
    <section class="card">
      <div class="report-filters">
        <select [ngModel]="tipo()" (ngModelChange)="tipo.set($event)" aria-label="Tipo de alerta">
          <option value="">Todas las alertas</option>
          @for (t of porTipo(); track t[0]) { <option [value]="t[0]">{{ t[0] }}</option> }
        </select>
        <button type="button" class="export-button" (click)="consultar()">Actualizar</button>
      </div>
      @if (error()) { <div class="message error">{{ error() }}</div> }
      <app-tabla-reporte id="alertas-auditoria" titulo="Alertas de auditoría" [periodo]="hoy" [columnas]="columnas" [filas]="filas()"
        [resaltar]="marcar" vacio="No hay alertas. Todo lo que se revisa está en orden." />
    </section>
  `,
  styles: [contadores],
})
export class AlertasAuditoria {
  private readonly api = inject(AuditoriaApi);
  readonly hoy = `Al ${new Date().toLocaleDateString('es-MX')}`;
  readonly datos = signal<Alerta[]>([]);
  readonly tipo = signal('');
  readonly error = signal('');
  readonly marcar = (f: Fila) => f['gravedad'] === 'Alta';
  readonly columnas: Columna[] = [
    { id: 'gravedad', titulo: 'Gravedad' }, { id: 'titulo', titulo: 'Alerta' }, { id: 'detalle', titulo: 'Detalle' }, { id: 'quien', titulo: 'Quién' },
    { id: 'clave', titulo: 'Clave' }, { id: 'lote', titulo: 'Lote' }, { id: 'folio', titulo: 'Folio' }, { id: 'fecha', titulo: 'Cuándo' },
  ];
  readonly porTipo = computed(() => {
    const m = new Map<string, number>();
    for (const a of this.datos()) m.set(a.titulo, (m.get(a.titulo) ?? 0) + 1);
    return [...m.entries()];
  });
  readonly graves = computed(() => this.datos().filter((a) => a.gravedad === 'ALTA').length);
  readonly filas = computed<Fila[]>(() => this.datos().filter((a) => !this.tipo() || a.titulo === this.tipo()).map((a) => ({
    ...a, gravedad: a.gravedad === 'ALTA' ? 'Alta' : 'Media', fecha: fechaHora(a.fecha),
  })));

  constructor() {
    this.consultar();
  }

  consultar(): void {
    this.error.set('');
    this.api.get<Alerta[]>('alertas').subscribe({ next: (l) => this.datos.set(l), error: (e) => this.error.set(e?.error?.mensaje ?? 'No se pudieron consultar las alertas.') });
  }
}

interface Responsable { clave: string; descripcion: string; piezas: number; responsable: string | null; desde: string | null; asignadoPor: string | null }
interface PeriodoResponsable { responsable: string; desde: string; asignadoPor: string; motivo: string | null; hasta: string | null; quitadoPor: string | null; motivoQuitado: string | null }

// Responsables por clave: quién responde hoy por cada clave con existencia y, al dar clic, quién lo hizo antes y desde/hasta cuándo.
@Component({
  selector: 'app-responsables-auditoria',
  imports: [FormsModule, TablaReporte],
  styleUrls: estilos,
  template: `
    <header class="screen-heading">
      <p class="eyebrow">Auditoría · Solo lectura</p>
      <h1>Responsables por clave</h1>
      <p>Cada clave con existencia en Farmacia y el químico que responde por ella hoy. Las que no tienen responsable van primero.
        Da clic en una clave para ver quién fue responsable antes, desde y hasta cuándo, quién lo asignó y por qué.</p>
    </header>
    <div class="counters-row">
      <span>Claves con existencia: <strong>{{ datos().length }}</strong></span>
      <span>Sin responsable: <strong>{{ sinResponsable() }}</strong></span>
    </div>
    <section class="card">
      <div class="report-filters">
        <input [ngModel]="buscar()" (ngModelChange)="buscar.set($event)" placeholder="Clave, medicamento o químico" />
      </div>
      <app-tabla-reporte id="responsables-auditoria" titulo="Responsables por clave" [columnas]="columnas" [filas]="filas()" [clicable]="true"
        [resaltar]="marcar" (elegir)="verHistorial($event)" />
      @if (elegida()) {
        <p class="drill"><strong>Historial de {{ elegida() }}</strong> <button type="button" class="link-button" (click)="elegida.set('')">Cerrar</button></p>
        <app-tabla-reporte id="responsables-historial" [titulo]="'Responsables de ' + elegida()" [columnas]="columnasHistorial" [filas]="filasHistorial()"
          vacio="Esta clave nunca ha tenido responsable." />
      }
    </section>
    <section class="card">
      <p>Conteos de los químicos (últimos 30 días). Cuentan a ciegas: ellos no ven lo que dice el sistema ni la diferencia, solo Auditoría.
        Los que no cuadran también salen en Alertas de auditoría.</p>
      <label><input type="checkbox" [ngModel]="soloDiferencias()" (ngModelChange)="soloDiferencias.set($event)" /> Solo los que no cuadran</label>
      <app-tabla-reporte id="conteos-auditoria" titulo="Conteos de los químicos" [columnas]="columnasConteos" [filas]="filasConteos()"
        [resaltar]="marcarConteo" vacio="Ningún químico ha contado en estos días." />
    </section>
  `,
  styles: [contadores],
})
export class ResponsablesAuditoria {
  private readonly api = inject(AuditoriaApi);
  readonly datos = signal<Responsable[]>([]);
  readonly historial = signal<PeriodoResponsable[]>([]);
  readonly conteos = signal<ConteoRegistrado[]>([]);
  readonly soloDiferencias = signal(false);
  readonly marcarConteo = (f: Fila) => Number(f['diferencia']) < 0;
  readonly columnasConteos: Columna[] = [
    { id: 'dia', titulo: 'Día' }, { id: 'quimico', titulo: 'Químico' }, { id: 'clave', titulo: 'Clave' }, { id: 'lote', titulo: 'Lote' },
    { id: 'estante', titulo: 'Estante' }, { id: 'numero', titulo: 'Conteo' }, { id: 'cantidad', titulo: 'Contó', numero: true },
    { id: 'sistema', titulo: 'Sistema', numero: true }, { id: 'diferencia', titulo: 'Diferencia', numero: true }, { id: 'registradoEn', titulo: 'Registrado' },
  ];
  readonly filasConteos = computed<Fila[]>(() => this.conteos().filter((c) => !this.soloDiferencias() || c.cantidad !== c.sistema)
    .map((c) => ({ ...c, dia: dia(c.dia), diferencia: c.cantidad - c.sistema, registradoEn: fechaHora(c.registradoEn) })));
  readonly buscar = signal('');
  readonly elegida = signal('');
  readonly marcar = (f: Fila) => !f['responsable'];
  readonly columnas: Columna[] = [
    { id: 'clave', titulo: 'Clave' }, { id: 'descripcion', titulo: 'Medicamento' }, { id: 'piezas', titulo: 'Piezas en Farmacia', numero: true },
    { id: 'responsable', titulo: 'Responsable' }, { id: 'desde', titulo: 'Desde' }, { id: 'asignadoPor', titulo: 'Lo asignó' },
  ];
  readonly columnasHistorial: Columna[] = [
    { id: 'responsable', titulo: 'Responsable' }, { id: 'desde', titulo: 'Desde' }, { id: 'asignadoPor', titulo: 'Lo asignó' }, { id: 'motivo', titulo: 'Motivo' },
    { id: 'hasta', titulo: 'Hasta' }, { id: 'quitadoPor', titulo: 'Lo quitó' }, { id: 'motivoQuitado', titulo: 'Motivo del cambio' },
  ];
  readonly sinResponsable = computed(() => this.datos().filter((r) => !r.responsable).length);
  readonly filas = computed<Fila[]>(() => {
    const t = this.buscar().trim().toLowerCase();
    return this.datos().filter((r) => !t || `${r.clave} ${r.descripcion} ${r.responsable ?? ''}`.toLowerCase().includes(t))
      .map((r) => ({ ...r, responsable: r.responsable ?? null, desde: dia(r.desde) }));
  });
  readonly filasHistorial = computed<Fila[]>(() => this.historial().map((h) => ({ ...h, desde: fechaHora(h.desde), hasta: h.hasta ? fechaHora(h.hasta) : 'Hoy' })));

  constructor() {
    this.api.get<Responsable[]>('responsables').subscribe({ next: (l) => this.datos.set(l), error: () => {} });
    inject(ResponsablesApi).conteos().subscribe({ next: (l) => this.conteos.set(l), error: () => {} });
  }

  verHistorial(f: Fila): void {
    this.elegida.set(String(f['clave']));
    this.api.get<PeriodoResponsable[]>('responsables/historial', { clave: String(f['clave']) }).subscribe({ next: (l) => this.historial.set(l), error: () => {} });
  }
}

interface InventarioClave { clave: string; descripcion: string; cajasAlmacen: number; piezasFarmacia: number; piezasPorCaja: number | null; totalPiezas: number | null; lotes: number }
interface LoteInventario { lote: string; caducidad: string; cajasAlmacen: number; piezasFarmacia: number; fuente: string }

// Inventario para Auditoría: general por clave (lotes sumados) y, al dar clic, sus lotes. El formato que pide la auditoría está pendiente.
@Component({
  selector: 'app-inventario-auditoria',
  imports: [FormsModule, TablaReporte],
  styleUrls: estilos,
  template: `
    <header class="screen-heading">
      <p class="eyebrow">Auditoría · Solo lectura</p>
      <h1>Inventario</h1>
      <p>La existencia de hoy, general por clave: Almacén en cajas, Farmacia en piezas y el total en piezas, con sus lotes sumados.
        Da clic en una clave para ver sus lotes con su caducidad y fuente.</p>
    </header>
    <div class="message">Pendiente: el formato de inventario que pide la auditoría. Cuando llegue la hoja, este reporte saldrá con esas columnas.</div>
    <section class="card">
      <div class="report-filters">
        <input [ngModel]="buscar()" (ngModelChange)="buscar.set($event)" placeholder="Clave o medicamento" />
      </div>
      <app-tabla-reporte id="inventario-auditoria" titulo="Inventario por clave" [periodo]="hoy" [columnas]="columnas" [filas]="filas()" [clicable]="true"
        (elegir)="verLotes($event)" />
      @if (elegida()) {
        <p class="drill"><strong>Lotes de {{ elegida() }}</strong> <button type="button" class="link-button" (click)="elegida.set('')">Cerrar</button></p>
        <app-tabla-reporte id="inventario-auditoria-lotes" [titulo]="'Lotes de ' + elegida()" [periodo]="hoy" [columnas]="columnasLotes" [filas]="filasLotes()" />
      }
    </section>
  `,
  styles: [contadores],
})
export class InventarioAuditoria {
  private readonly api = inject(AuditoriaApi);
  readonly hoy = `Al ${new Date().toLocaleDateString('es-MX')}`;
  readonly datos = signal<InventarioClave[]>([]);
  readonly lotes = signal<LoteInventario[]>([]);
  readonly buscar = signal('');
  readonly elegida = signal('');
  readonly columnas: Columna[] = [
    { id: 'clave', titulo: 'Clave' }, { id: 'descripcion', titulo: 'Medicamento' }, { id: 'lotes', titulo: 'Lotes', numero: true },
    { id: 'cajasAlmacen', titulo: 'Almacén (cajas)', numero: true }, { id: 'piezasFarmacia', titulo: 'Farmacia (piezas)', numero: true },
    { id: 'piezasPorCaja', titulo: 'Piezas por caja' }, { id: 'totalPiezas', titulo: 'Total (piezas)', numero: true },
  ];
  readonly columnasLotes: Columna[] = [
    { id: 'lote', titulo: 'Lote' }, { id: 'caducidad', titulo: 'Caducidad' }, { id: 'cajasAlmacen', titulo: 'Almacén (cajas)', numero: true },
    { id: 'piezasFarmacia', titulo: 'Farmacia (piezas)', numero: true }, { id: 'fuente', titulo: 'Fuente' },
  ];
  readonly filas = computed<Fila[]>(() => {
    const t = this.buscar().trim().toLowerCase();
    return this.datos().filter((r) => !t || `${r.clave} ${r.descripcion}`.toLowerCase().includes(t)).map((r) => ({ ...r }));
  });
  readonly filasLotes = computed<Fila[]>(() => this.lotes().map((l) => ({ ...l, caducidad: dia(l.caducidad) })));

  constructor() {
    this.api.get<InventarioClave[]>('transparencia/inventario').subscribe({ next: (l) => this.datos.set(l), error: () => {} });
  }

  verLotes(f: Fila): void {
    this.elegida.set(String(f['clave']));
    this.api.get<LoteInventario[]>('transparencia/inventario/lotes', { clave: String(f['clave']) }).subscribe({ next: (l) => this.lotes.set(l), error: () => {} });
  }
}
