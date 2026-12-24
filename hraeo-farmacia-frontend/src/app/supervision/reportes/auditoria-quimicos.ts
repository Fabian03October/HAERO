import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { forkJoin } from 'rxjs';
import { Session } from '../../auth/session';
import { PUESTO_ETIQUETA, Puesto } from '../../admin/usuarios-api';
import { AuditoriaApi, filtroGuardado, mesActual, periodoTexto } from './auditoria-api';
import { COLUMNAS_MOVIMIENTOS, Movimiento, filaMovimiento } from './bitacora';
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
  imports: [FormsModule, RouterLink, TablaReporte],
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
        <p class="drill"><strong>Casos de {{ elegido() }}</strong>
          <a [routerLink]="['/supervision/auditoria/ficha']" [queryParams]="{ usuario: elegidoId() }">Ver su ficha completa</a>
          <button type="button" class="link-button" (click)="elegido.set('')">Cerrar</button></p>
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
  readonly elegidoId = signal<number | null>(null);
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
    this.elegidoId.set(Number(f['usuarioId']));
    this.api.get<Caso[]>('errores/casos', { desde: this.desde(), hasta: this.hasta(), usuario: String(f['usuarioId']) })
      .subscribe({ next: (l) => this.casos.set(l), error: (e) => this.error.set(e?.error?.mensaje ?? 'No se pudieron consultar los casos.') });
  }
}

interface Revision { resultado: string; nota: string | null; usuario: string; fecha: string }
interface Alerta {
  gravedad: string; tipo: string; titulo: string; detalle: string; quien: string | null; clave: string | null; lote: string | null;
  folio: string | null; fecha: string | null; llave: string; revision: Revision | null;
}
interface RevisionGuardada { titulo: string; detalle: string | null; resultado: string; nota: string | null; usuario: string; fecha: string }
interface Persona { id: number; nombre: string; area: string }
type Estado = 'PENDIENTES' | 'REVISADAS' | 'TODAS';
const RESULTADOS = ['Se habló con el químico', 'Error justificado', 'Se corrigió', 'Se turnó a la jefa de área', 'Sin novedad'];

// Alertas de auditoría: lo que el sistema detecta solo, y su seguimiento (quién la revisó, qué se hizo y cuándo).
@Component({
  selector: 'app-alertas-auditoria',
  imports: [FormsModule, TablaReporte],
  styleUrls: estilos,
  template: `
    <header class="screen-heading">
      <p class="eyebrow">Auditoría</p>
      <h1>Alertas de auditoría</h1>
      <p>Lo que hay que revisar (últimos 30 días): químicos con 5 errores o más, lotes caducados que se surtieron, caducos o dañados
        sin mandar a Almacén, actas sin recibir, sin firmar o con piezas de menos, despachos con cajas de menos o sin vale firmado,
        claves con muchas devoluciones (posible mal uso), conteos que no cuadran con el sistema (el químico no lo ve), extravíos,
        préstamos vencidos, químicos que no han entrado al sistema, recetas cerradas como entregadas antes de SICOMED, muchos cambios
        de fecha, extravíos repetidos, entradas directas sin motivo y surtidos fuera del turno.
        Da clic en una alerta para anotar qué se hizo; en el nombre de la persona, para ver su ficha.</p>
    </header>
    <div class="counters-row">
      <span>Por revisar: <strong>{{ pendientes() }}</strong></span>
      <span>Graves por revisar: <strong>{{ graves() }}</strong></span>
      <span>Revisadas: <strong>{{ datos().length - pendientes() }}</strong></span>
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
      <app-tabla-reporte id="alertas-auditoria" titulo="Alertas de auditoría" [periodo]="hoy" [columnas]="columnas" [filas]="filas()"
        [clicable]="true" [resaltar]="marcar" (elegir)="elegir($event)" (elegirCelda)="verFicha($event)"
        [vacio]="estado() === 'PENDIENTES' ? 'No hay alertas por revisar.' : 'No hay alertas con estos filtros.'" />
    </section>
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
  styles: [contadores, `.revision-form { margin-bottom: 12px; } .revision-form p { margin: 4px 0; } .revision-form input { min-width: 280px; }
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
  readonly visibles = computed(() => this.datos().filter((a) =>
    this.estado() === 'TODAS' || (this.estado() === 'PENDIENTES') === !a.revision));
  readonly porTipo = computed(() => {
    const m = new Map<string, number>();
    for (const a of this.visibles()) m.set(nombreTipo(a), (m.get(nombreTipo(a)) ?? 0) + 1);
    return [...m.entries()];
  });
  readonly pendientes = computed(() => this.datos().filter((a) => !a.revision).length);
  readonly graves = computed(() => this.datos().filter((a) => !a.revision && a.gravedad === 'ALTA').length);
  readonly filas = computed<Fila[]>(() => this.visibles().filter((a) => !this.tipo() || nombreTipo(a) === this.tipo()).map((a) => ({
    llave: a.llave, gravedad: a.gravedad === 'ALTA' ? 'Alta' : 'Media', titulo: a.titulo, detalle: a.detalle, quien: a.quien, clave: a.clave,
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

/** El tipo de una alerta para agrupar ("Químico con muchos errores" y no "Juan tiene 6 errores"). */
function nombreTipo(a: Alerta): string {
  return TIPO_ALERTA[a.tipo] ?? a.titulo;
}
const TIPO_ALERTA: Record<string, string> = {
  ERRORES: 'Químico con muchos errores', CLAVE_DEVOLUCIONES: 'Clave con muchas devoluciones', CAMBIOS_FECHA: 'Muchos cambios de fecha',
  EXTRAVIOS: 'Extravíos repetidos', FUERA_TURNO: 'Surtidos fuera del turno', CONTEO_DIFERENCIA: 'Conteo que no cuadra', SIN_ENTRAR: 'No ha usado el sistema',
};

interface Ficha {
  id: number; nombre: string; usuario: string; rol: string; puesto: string | null; turno: string | null; activo: boolean; ultimoAcceso: string | null;
  alta: string | null; clavesACargo: number; surtidos: number; piezasSurtidas: number; devolucionesHechas: number; bajas: Record<string, number>;
  entradasDirectas: number; cambiosFecha: number; conteos: number; conteosConDiferencia: number;
}

// Ficha por químico: todo lo que hizo una persona en un periodo, para llamarla a auditoría sabiendo qué pasó.
@Component({
  selector: 'app-ficha-quimico',
  imports: [FormsModule, TablaReporte],
  styleUrls: estilos,
  template: `
    <header class="screen-heading">
      <p class="eyebrow">Auditoría · Solo lectura</p>
      <h1>Ficha por químico</h1>
      <p>Todo lo de una persona en el periodo: quién es, cuánto surtió, sus errores e irregularidades, sus alertas y cada movimiento
        con qué, cuándo, dónde y por qué.</p>
    </header>
    <section class="card">
      <div class="report-filters">
        <select [ngModel]="usuario()" (ngModelChange)="usuario.set($event)" aria-label="Persona">
          <option [ngValue]="null">Elige a la persona</option>
          @for (p of personas(); track p.id) { <option [ngValue]="p.id">{{ p.nombre }} ({{ p.area === 'ALMACEN' ? 'Almacén' : p.area === 'FARMACIA' ? 'Farmacia' : p.area }})</option> }
        </select>
        <label>Desde <input type="date" [ngModel]="desde()" (ngModelChange)="desde.set($event)" /></label>
        <label>hasta <input type="date" [ngModel]="hasta()" (ngModelChange)="hasta.set($event)" /></label>
        <button type="button" class="export-button" (click)="consultar()" [disabled]="!usuario() || cargando()">{{ cargando() ? 'Consultando…' : 'Consultar' }}</button>
      </div>
      @if (error()) { <div class="message error">{{ error() }}</div> }
    </section>
    @if (ficha(); as f) {
      <section class="card ficha">
        <h2>{{ f.nombre }} <small>({{ f.usuario }})</small></h2>
        <div class="counters-row">
          <span>Puesto: <strong>{{ f.puesto ? puestos[$any(f.puesto)] ?? f.puesto : '—' }}</strong></span>
          <span>Turno: <strong>{{ f.turno ? f.turno.toLowerCase() : 'sin capturar' }}</strong></span>
          <span>{{ f.activo ? 'Activo' : 'Dado de baja' }}</span>
          <span>Último acceso: <strong>{{ f.ultimoAcceso ? fh(f.ultimoAcceso) : 'nunca' }}</strong></span>
          <span>Claves a su cargo: <strong>{{ f.clavesACargo }}</strong></span>
        </div>
        <div class="counters-row">
          <span>Surtidos: <strong>{{ f.surtidos }}</strong> ({{ f.piezasSurtidas.toLocaleString('es-MX') }} piezas)</span>
          <span>Errores: <strong>{{ errores() }}</strong></span>
          <span>Irregularidades: <strong>{{ irregularidades() }}</strong></span>
          <span>Devoluciones que registró: <strong>{{ f.devolucionesHechas }}</strong></span>
          <span>Cambios de fecha: <strong>{{ f.cambiosFecha }}</strong></span>
          <span>Entradas directas: <strong>{{ f.entradasDirectas }}</strong></span>
          <span>Conteos: <strong>{{ f.conteos }}</strong> ({{ f.conteosConDiferencia }} no cuadran)</span>
          @for (b of bajas(); track b[0]) { <span>Bajas por {{ b[0].toLowerCase() }}: <strong>{{ b[1] }}</strong></span> }
        </div>
      </section>
      <section class="card">
        <app-tabla-reporte id="ficha-alertas" [titulo]="'Alertas de ' + f.nombre" [periodo]="'Últimos 30 días'" [columnas]="columnasAlertas"
          [filas]="filasAlertas()" vacio="Sin alertas activas." />
        <app-tabla-reporte id="ficha-casos" [titulo]="'Errores e irregularidades de ' + f.nombre" [periodo]="periodo()" [columnas]="columnasCasos"
          [filas]="filasCasos()" vacio="Sin errores ni irregularidades." />
        <app-tabla-reporte id="ficha-movimientos" [titulo]="'Movimientos de ' + f.nombre" [periodo]="periodo()" [columnas]="columnasMovimientos"
          [filas]="filasMovimientos()" vacio="Sin movimientos en el periodo." />
        @if (recortado()) { <p><small>Se muestran los primeros 20,000 movimientos; acorta el periodo para ver todos.</small></p> }
      </section>
    }
  `,
  styles: [contadores, `.ficha h2 { margin: 0 0 8px; }`],
})
export class FichaQuimico {
  private readonly api = inject(AuditoriaApi);
  readonly puestos: Record<string, string> = PUESTO_ETIQUETA as Record<Puesto, string>;
  readonly fh = fechaHora;
  readonly personas = signal<Persona[]>([]);
  readonly usuario = signal<number | null>(null);
  readonly desde = signal(hace(30));
  readonly hasta = signal(new Date().toLocaleDateString('en-CA'));
  readonly ficha = signal<Ficha | null>(null);
  readonly casos = signal<Caso[]>([]);
  readonly movimientos = signal<Movimiento[]>([]);
  readonly recortado = signal(false);
  readonly alertas = signal<Alerta[]>([]);
  readonly cargando = signal(false);
  readonly error = signal('');
  readonly periodo = signal('');
  readonly columnasAlertas: Columna[] = [
    { id: 'gravedad', titulo: 'Gravedad' }, { id: 'titulo', titulo: 'Alerta' }, { id: 'detalle', titulo: 'Detalle' }, { id: 'clave', titulo: 'Clave' },
    { id: 'lote', titulo: 'Lote' }, { id: 'folio', titulo: 'Folio' }, { id: 'fecha', titulo: 'Cuándo' }, { id: 'seguimiento', titulo: 'Seguimiento' },
  ];
  readonly columnasCasos: Columna[] = [
    { id: 'fecha', titulo: 'Cuándo' }, { id: 'categoria', titulo: 'Error o irregularidad' }, { id: 'tipo', titulo: 'Qué pasó' },
    { id: 'clave', titulo: 'Clave' }, { id: 'lote', titulo: 'Lote' }, { id: 'motivo', titulo: 'Motivo' }, { id: 'folio', titulo: 'Folio' },
  ];
  readonly columnasMovimientos = COLUMNAS_MOVIMIENTOS.filter((c) => c.id !== 'usuario');
  readonly errores = computed(() => this.casos().filter((c) => c.categoria === 'ERROR').length);
  readonly irregularidades = computed(() => this.casos().length - this.errores());
  readonly bajas = computed(() => Object.entries(this.ficha()?.bajas ?? {}));
  readonly filasAlertas = computed<Fila[]>(() => this.alertas().filter((a) => a.quien === this.ficha()?.nombre).map((a) => ({
    gravedad: a.gravedad === 'ALTA' ? 'Alta' : 'Media', titulo: a.titulo, detalle: a.detalle, clave: a.clave, lote: a.lote, folio: a.folio,
    fecha: fechaHora(a.fecha), seguimiento: a.revision ? `${a.revision.resultado} · ${a.revision.usuario}` : 'Por revisar',
  })));
  readonly filasCasos = computed<Fila[]>(() => this.casos().map((c) => ({ ...c, fecha: fechaHora(c.fecha), categoria: c.categoria === 'ERROR' ? 'Error' : 'Irregularidad' })));
  readonly filasMovimientos = computed<Fila[]>(() => this.movimientos().map(filaMovimiento));

  constructor() {
    const id = Number(inject(ActivatedRoute).snapshot.queryParamMap.get('usuario'));
    this.api.get<Persona[]>('bitacora/personas').subscribe({ next: (l) => this.personas.set(l), error: () => {} });
    if (id) {
      this.usuario.set(id);
      this.consultar();
    }
  }

  consultar(): void {
    const id = this.usuario();
    if (!id) return;
    this.error.set('');
    this.cargando.set(true);
    const periodo = { desde: this.desde(), hasta: this.hasta() };
    forkJoin([
      this.api.get<Ficha>(`quimicos/${id}/ficha`, periodo),
      this.api.get<Caso[]>('errores/casos', { ...periodo, usuario: String(id) }),
      this.api.get<{ movimientos: Movimiento[]; recortado: boolean }>('bitacora', { ...periodo, usuario: String(id) }),
      this.api.get<Alerta[]>('alertas'),
    ]).subscribe({
      next: ([f, c, m, a]) => {
        this.ficha.set(f);
        this.casos.set(c);
        this.movimientos.set(m.movimientos);
        this.recortado.set(m.recortado);
        this.alertas.set(a);
        this.periodo.set(periodoTexto(this.desde(), this.hasta()));
        this.cargando.set(false);
      },
      error: (e) => { this.error.set(e?.error?.mensaje ?? 'No se pudo consultar la ficha.'); this.cargando.set(false); },
    });
  }
}

function hace(dias: number): string {
  const d = new Date();
  d.setDate(d.getDate() - dias);
  return d.toLocaleDateString('en-CA');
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
