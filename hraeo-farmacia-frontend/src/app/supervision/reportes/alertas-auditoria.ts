import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { Session } from '../../auth/session';
import { AuditoriaApi, filtroGuardado, mesActual, periodoTexto } from './auditoria-api';
import { GraficaBarras, sumarPor } from './grafica-barras';
import { Columna, Fila, TablaReporte } from './tabla-reporte';
import { VistaGraficas } from './vista-graficas';
import { CADUCADO_SIN_TERMINAR, GRAVEDAD, fechaHora, contadores, Alerta, RevisionGuardada, Persona, nombreTipo } from './auditoria-comun';

type Estado = 'PENDIENTES' | 'REVISADAS' | 'TODAS';
const RESULTADOS = ['Se habló con el químico', 'Error justificado', 'Se corrigió', 'Se turnó a la jefa de área', 'Sin novedad'];

// Alertas de auditoría: lo que el sistema detecta solo, y su seguimiento (quién la revisó, qué se hizo y cuándo).
@Component({
  selector: 'app-alertas-auditoria',
  imports: [FormsModule, GraficaBarras, TablaReporte, VistaGraficas],
  styleUrls: ['../../almacen/recepcion-almacen/recepcion-comun.css', '../../almacen/despacho/despacho-comun.css', './reportes.css'],
  template: `
    <header class="screen-heading">
      <p class="eyebrow">Auditoría</p>
      <h1>Alertas de auditoría</h1>
      <p>Lo que hay que revisar (últimos 30 días): químicos con 5 errores o más, lotes caducados que se surtieron, caducos o dañados
        sin mandar a Almacén, actas sin recibir, sin firmar o con piezas de menos, despachos con cajas de menos o sin vale firmado,
        claves con muchas devoluciones (posible mal uso), entregas del doble o más de lo indicado, conteos que no cuadran con el sistema (el químico no lo ve), extravíos,
        préstamos vencidos, químicos que no han entrado al sistema, recetas cerradas como entregadas antes de SICOMED, muchos cambios
        de fecha, extravíos repetidos, entradas directas sin motivo, surtidos fuera del turno, claves en desabasto y lotes caducados que
        siguen en existencia. Los que están por caducar van aparte, al final, con el tiempo que les queda.
        Da clic en una alerta para anotar qué se hizo; en el nombre de la persona, para ver su ficha.</p>
    </header>
    @if (caducados().length) {
      <div class="banner error caducados" role="alert">
        <strong>Medicamento caducado o dañado sin terminar</strong>
        @for (t of caducados(); track t[0]) { <button type="button" class="link-button" (click)="ver(t[0])">{{ t[0] }} ({{ t[1] }})</button> }
      </div>
    }
    <div class="counters-row">
      <span>Por revisar: <strong>{{ pendientes() }}</strong></span>
      <span>Graves por revisar: <strong>{{ graves() }}</strong></span>
      <span>Revisadas: <strong>{{ alertas().length - pendientes() }}</strong></span>
    </div>
    <section class="card">
      <div class="report-filters">
        <select [ngModel]="estado()" (ngModelChange)="estado.set($event)" aria-label="Estado">
          <option value="PENDIENTES">Por revisar</option>
          <option value="REVISADAS">Revisadas</option>
          <option value="TODAS">Todas</option>
        </select>
        <select [ngModel]="tipo()" (ngModelChange)="tipo.set($event)" aria-label="Tipo de alerta">
          <option value="">Todos los tipos</option>
          @for (t of porTipo(); track t[0]) { <option [value]="t[0]">{{ t[0] }} ({{ t[1] }})</option> }
        </select>
        <button type="button" class="export-button" (click)="consultar()">Actualizar</button>
      </div>
      @if (error()) { <div class="message error">{{ error() }}</div> }
      @if (elegida(); as a) {
        <div class="card revision-form">
          <strong>{{ a.titulo }}</strong>
          <p>{{ a.detalle }}@if (a.quien) { · {{ a.quien }} }@if (a.clave) { · {{ a.clave }} }@if (a.lote) { · lote {{ a.lote }} }@if (a.folio) { · {{ a.folio }} }</p>
          @if (a.revision; as r) {
            <p>Revisada por {{ r.usuario }} el {{ fh(r.fecha) }}: <strong>{{ r.resultado }}</strong>@if (r.nota) { · {{ r.nota }} }</p>
          }
          @if (puede) {
            <div class="report-filters">
              @if (a.revision) {
                <button type="button" class="export-button secondary" (click)="guardar(a, 'Reabrir')" [disabled]="enviando()">Volver a poner por revisar</button>
              } @else {
                <select [ngModel]="resultado()" (ngModelChange)="resultado.set($event)" aria-label="Qué se hizo">
                  <option value="">¿Qué se hizo?</option>
                  @for (r of resultados; track r) { <option [value]="r">{{ r }}</option> }
                </select>
                <input [ngModel]="nota()" (ngModelChange)="nota.set($event)" placeholder="Nota (opcional)" maxlength="500" />
                <button type="button" class="export-button" (click)="guardar(a, resultado())" [disabled]="enviando() || !resultado()">Marcar como revisada</button>
              }
              <button type="button" class="export-button secondary" (click)="elegida.set(null)">Cerrar</button>
            </div>
          } @else {
            <p><small>Solo Auditoría y el jefe general anotan el seguimiento.</small>
              <button type="button" class="link-button" (click)="elegida.set(null)">Cerrar</button></p>
          }
          @if (historial().length) {
            <small>Historial:</small>
            <ul>
              @for (h of historial(); track h.fecha) { <li>{{ fh(h.fecha) }} · {{ h.usuario }} · {{ h.resultado }}@if (h.nota) { · {{ h.nota }} }</li> }
            </ul>
          }
        </div>
      }
      <app-vista-graficas #vistaAlertas>
<div graficas><app-grafica-barras titulo="Alertas por tipo" [filas]="graficaTipo()" [clicable]="true" (elegir)="tipo.set($any($event)['etiqueta']); vistaAlertas.tablas.set(true)" /></div>
      <app-tabla-reporte id="alertas-auditoria" titulo="Alertas de auditoría" [periodo]="hoy" [columnas]="columnas" [filas]="filas()"
        [clicable]="true" [resaltar]="marcar" (elegir)="elegir($event)" (elegirCelda)="verFicha($event)"
        [vacio]="estado() === 'PENDIENTES' ? 'No hay alertas por revisar.' : 'No hay alertas con estos filtros.'" />
</app-vista-graficas>
    </section>
    @if (porCaducar().length) {
      <details class="card">
        <summary><strong>Lotes por caducar en 3 meses o menos: {{ porCaducar().length }}</strong> (solo aviso, el más próximo primero)</summary>
        <app-tabla-reporte id="alertas-por-caducar" titulo="Lotes por caducar" [periodo]="hoy" [columnas]="columnasPorCaducar" [filas]="porCaducar()" />
      </details>
    }
    <section class="card">
      <p><strong>Informe de seguimiento</strong>: todo lo que se revisó en el periodo, aunque la alerta ya no esté activa.</p>
      <div class="report-filters">
        <label>Desde <input type="date" [ngModel]="desde()" (ngModelChange)="desde.set($event)" /></label>
        <label>hasta <input type="date" [ngModel]="hasta()" (ngModelChange)="hasta.set($event)" /></label>
        <button type="button" class="export-button" (click)="consultarRevisadas()">Consultar</button>
      </div>
      <app-tabla-reporte id="alertas-revisadas" titulo="Seguimiento de alertas de auditoría" [periodo]="periodoRevisadas()" [columnas]="columnasRevisadas"
        [filas]="filasRevisadas()" vacio="No se revisó ninguna alerta en este periodo." />
    </section>
  `,
  styles: [contadores, `.caducados { display: flex; flex-wrap: wrap; gap: 6px 14px; margin-bottom: 12px; } summary { cursor: pointer; }
    .revision-form { margin-bottom: 12px; } .revision-form p { margin: 4px 0; } .revision-form input { min-width: 280px; }
    .revision-form ul { margin: 4px 0 0; font-size: 13px; }`],
})
export class AlertasAuditoria {
  private readonly api = inject(AuditoriaApi);
  private readonly router = inject(Router);
  readonly puede = ['AUXILIAR_AUDITORIA', 'JEFE_GENERAL'].includes(inject(Session).usuarioActual()?.puesto ?? '');
  readonly resultados = RESULTADOS;
  readonly fh = fechaHora;
  readonly hoy = `Al ${new Date().toLocaleDateString('es-MX')}`;
  readonly datos = signal<Alerta[]>([]);
  readonly personas = signal<Persona[]>([]);
  readonly estado = filtroGuardado<Estado>('alertas-auditoria', 'estado', 'PENDIENTES');
  readonly tipo = signal('');
  readonly error = signal('');
  readonly elegida = signal<Alerta | null>(null);
  readonly resultado = signal('');
  readonly nota = signal('');
  readonly historial = signal<RevisionGuardada[]>([]);
  readonly enviando = signal(false);
  readonly desde = signal(mesActual().desde);
  readonly hasta = signal(mesActual().hasta);
  readonly revisadas = signal<RevisionGuardada[]>([]);
  readonly periodoRevisadas = signal('');
  readonly marcar = (f: Fila) => f['gravedad'] === 'Alta' && !f['seguimiento'];
  readonly columnas: Columna[] = [
    { id: 'gravedad', titulo: 'Gravedad' }, { id: 'titulo', titulo: 'Alerta' }, { id: 'detalle', titulo: 'Detalle' }, { id: 'quien', titulo: 'Quién', clic: true },
    { id: 'clave', titulo: 'Clave' }, { id: 'lote', titulo: 'Lote' }, { id: 'folio', titulo: 'Folio' }, { id: 'fecha', titulo: 'Cuándo' },
    { id: 'seguimiento', titulo: 'Seguimiento' },
  ];
  readonly columnasRevisadas: Columna[] = [
    { id: 'fecha', titulo: 'Cuándo se revisó' }, { id: 'usuario', titulo: 'Quién la revisó' }, { id: 'titulo', titulo: 'Alerta' },
    { id: 'detalle', titulo: 'Detalle' }, { id: 'resultado', titulo: 'Qué se hizo' }, { id: 'nota', titulo: 'Nota' },
  ];
  /** Las alertas por revisar; los avisos de lotes por caducar no cuentan aquí. */
  readonly alertas = computed(() => this.datos().filter((a) => a.gravedad !== 'AVISO'));
  readonly porCaducar = computed<Fila[]>(() => this.datos().filter((a) => a.gravedad === 'AVISO')
    .map((a) => ({ clave: a.clave, lote: a.lote, detalle: a.detalle, quien: a.quien })));
  readonly columnasPorCaducar: Columna[] = [
    { id: 'clave', titulo: 'Clave' }, { id: 'lote', titulo: 'Lote' }, { id: 'detalle', titulo: 'Cuánto le queda' }, { id: 'quien', titulo: 'Responsable' },
  ];
  /** Lo caducado que no se ha terminado, por tipo: sigue en existencia, sin acta, sin recibir o sin firmar. */
  readonly caducados = computed(() => {
    const m = new Map<string, number>();
    for (const a of this.alertas()) {
      if (!a.revision && CADUCADO_SIN_TERMINAR.includes(a.tipo)) m.set(nombreTipo(a), (m.get(nombreTipo(a)) ?? 0) + 1);
    }
    return [...m.entries()];
  });
  readonly visibles = computed(() => this.alertas().filter((a) =>
    this.estado() === 'TODAS' || (this.estado() === 'PENDIENTES') === !a.revision));
  readonly porTipo = computed(() => {
    const m = new Map<string, number>();
    for (const a of this.visibles()) m.set(nombreTipo(a), (m.get(nombreTipo(a)) ?? 0) + 1);
    return [...m.entries()];
  });
  readonly graficaTipo = computed(() => sumarPor(this.visibles(), nombreTipo));
  readonly pendientes = computed(() => this.alertas().filter((a) => !a.revision).length);
  readonly graves = computed(() => this.alertas().filter((a) => !a.revision && a.gravedad === 'ALTA').length);
  readonly filas = computed<Fila[]>(() => this.visibles().filter((a) => !this.tipo() || nombreTipo(a) === this.tipo()).map((a) => ({
    llave: a.llave, gravedad: GRAVEDAD[a.gravedad], titulo: a.titulo, detalle: a.detalle, quien: a.quien, clave: a.clave,
    lote: a.lote, folio: a.folio, fecha: fechaHora(a.fecha),
    seguimiento: a.revision ? `${a.revision.resultado} · ${a.revision.usuario}, ${fechaHora(a.revision.fecha)}` : null,
  })));
  readonly filasRevisadas = computed<Fila[]>(() => this.revisadas().map((r) => ({ ...r, fecha: fechaHora(r.fecha) })));

  constructor() {
    this.consultar();
    this.consultarRevisadas();
    this.api.get<Persona[]>('bitacora/personas').subscribe({ next: (l) => this.personas.set(l), error: () => {} });
  }

  consultar(): void {
    this.error.set('');
    this.api.get<Alerta[]>('alertas').subscribe({ next: (l) => this.datos.set(l), error: (e) => this.error.set(e?.error?.mensaje ?? 'No se pudieron consultar las alertas.') });
  }

  consultarRevisadas(): void {
    this.api.get<RevisionGuardada[]>('alertas/revisadas', { desde: this.desde(), hasta: this.hasta() }).subscribe({
      next: (l) => { this.revisadas.set(l); this.periodoRevisadas.set(periodoTexto(this.desde(), this.hasta())); },
      error: (e) => this.error.set(e?.error?.mensaje ?? 'No se pudo consultar el seguimiento.'),
    });
  }

  ver(tipo: string): void {
    this.estado.set('PENDIENTES');
    this.tipo.set(tipo);
  }

  elegir(f: Fila): void {
    const a = this.datos().find((x) => x.llave === f['llave']);
    if (!a) return;
    this.elegida.set(a);
    this.resultado.set('');
    this.nota.set('');
    this.historial.set([]);
    this.api.get<RevisionGuardada[]>('alertas/revision', { llave: a.llave }).subscribe({ next: (h) => this.historial.set(h), error: () => {} });
  }

  verFicha(e: { fila: Fila; columna: string }): void {
    const p = this.personas().find((x) => x.nombre === e.fila['quien']);
    if (p) this.router.navigate(['/supervision/auditoria/ficha'], { queryParams: { usuario: p.id } });
  }

  guardar(a: Alerta, resultado: string): void {
    this.enviando.set(true);
    this.error.set('');
    this.api.enviar<Alerta>('POST', 'alertas/revision', { llave: a.llave, resultado, nota: this.nota() }).subscribe({
      next: (nueva) => {
        this.datos.set(this.datos().map((x) => (x.llave === nueva.llave ? nueva : x)));
        this.elegida.set(null);
        this.enviando.set(false);
        this.consultarRevisadas();
      },
      error: (e) => { this.error.set(e?.error?.mensaje ?? 'No se pudo guardar.'); this.enviando.set(false); },
    });
  }
}
