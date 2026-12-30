import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Session } from '../../auth/session';
import { DocumentoFirmado, DocumentosFirmadosApi } from '../../shared/documento-firmado/documentos-firmados-api';
import { AuditoriaApi, SIN_FUENTE, mesActual, periodoTexto, filtroGuardado } from './auditoria-api';
import { veePacientes } from './entradas-salidas';
import { GraficaBarras, Serie, sumarPor } from './grafica-barras';
import { Columna, Fila, TablaReporte } from './tabla-reporte';
import { VistaGraficas } from './vista-graficas';

interface Caducado {
  fecha: string; area: string; clave: string; descripcion: string; lote: string; caducidad: string; cantidad: number; unidad: string;
  origen: string | null; proveedor: string | null; fuente: string; actaId: number | null; actaEstatus: string | null; firmada: boolean;
  bajaPor: string | null; capturadaEn: string | null; motivo: string | null; entrego: string | null; actaEn: string | null;
  recibio: string | null; recibidaEn: string | null; piezasEnviadas: number | null; piezasRecibidas: number | null;
  motivoDiferencia: string | null; firmadaPor: string | null; firmadaEn: string | null; deshizo: string | null;
  deshechaEn: string | null; motivoDeshacer: string | null;
}
interface Partida { fecha: string; area: string; receta: string; paciente: string; expediente: string; clave: string; descripcion: string; lote: string; fuente: string; piezas: number }
type Vista = 'CLAVE' | 'LOTE' | 'PACIENTES';

const dia = (f: string) => f.slice(0, 10).split('-').reverse().join('/');
const fechaHora = (f: string | null) => (f ? new Date(f).toLocaleString('es-MX', { dateStyle: 'short', timeStyle: 'short' }) : null);
const otroDia = (c: Caducado) => c.area === 'FARMACIA' && !!c.capturadaEn && c.capturadaEn.slice(0, 10) !== c.fecha.slice(0, 10);
const faltan = (c: Caducado) => (c.piezasEnviadas !== null && c.piezasRecibidas !== null ? c.piezasEnviadas - c.piezasRecibidas : 0);
const sinActa = (c: Caducado) => c.area === 'FARMACIA' && (!c.actaId || c.actaEstatus === 'DESHECHA');
const sinFirma = (c: Caducado) => c.actaEstatus === 'RECIBIDA' && !c.firmada;
const AREAS: Record<string, string> = { HOSPITALIZACION: 'Hospitalización', QUIMIOTERAPIA: 'Quimioterapia', CONSULTA: 'Ventanilla', QUIROFANO: 'Quirófano' };

/** En qué paso va el caduco: de la baja en Farmacia hasta el acta firmada en Almacén. */
function paso(c: Caducado): string {
  if (c.area === 'ALMACEN') return 'Baja en Almacén';
  if (!c.actaId) return 'Dado de baja; falta mandarlo a Almacén en un acta';
  if (c.actaEstatus === 'DESHECHA') return 'El acta se deshizo; falta mandarlo en otra';
  if (c.actaEstatus === 'ENVIADA') return 'Enviado a Almacén; falta que lo reciba';
  return c.firmada ? 'Entregado a Almacén con acta firmada' : 'Recibido en Almacén; falta subir el acta firmada';
}

// Caducados con trazabilidad: general por clave (los lotes sumados) → por lote con toda su cadena → pacientes a los que se les dio.
@Component({
  selector: 'app-caducados-reporte',
  imports: [FormsModule, GraficaBarras, TablaReporte, VistaGraficas],
  styleUrls: ['../../almacen/recepcion-almacen/recepcion-comun.css', '../../almacen/despacho/despacho-comun.css', './reportes.css'],
  template: `
    <header class="screen-heading">
      <p class="eyebrow">Auditoría · Solo lectura</p>
      <h1>Caducados con trazabilidad</h1>
      <p><strong>General</strong>: lo que caducó en el periodo por clave, con sus lotes sumados (Farmacia en piezas, Almacén en cajas) y
        lo que falta en la cadena. Da clic en una clave para ver <strong>sus lotes</strong> con toda la cadena: quién lo dio de baja y cuándo lo
        capturó, quién entregó el acta, quién la recibió en Almacén y si llegaron todas las piezas, quién subió el acta firmada
        (clic en el folio para abrirla) y si se deshizo. Da clic en un lote para ver <strong>a qué pacientes se les dio</strong>.</p>
    </header>

    <div class="counters-row">
      <span>Claves: <strong>{{ porClave().length }}</strong></span>
      <span>Farmacia: <strong>{{ totales().farmacia.toLocaleString('es-MX') }}</strong> piezas</span>
      <span>Almacén: <strong>{{ totales().almacen.toLocaleString('es-MX') }}</strong> cajas</span>
      <span>Falta mandar a Almacén: <strong>{{ totales().sinActa }}</strong></span>
      <span>Actas sin firmar: <strong>{{ totales().sinFirma }}</strong></span>
      <span>Con piezas faltantes: <strong>{{ totales().diferencias }}</strong></span>
      <span>Capturadas otro día: <strong>{{ totales().otroDia }}</strong></span>
    </div>

    <section class="card">
      <div class="report-filters">
        <select [ngModel]="vista()" (ngModelChange)="cambiarVista($event)" aria-label="Vista">
          <option value="CLAVE">General por clave</option>
          <option value="LOTE">Por lote</option>
          @if (pacientes) { <option value="PACIENTES">Pacientes a los que se les dio</option> }
        </select>
        <label>Desde <input type="date" [ngModel]="desde()" (ngModelChange)="desde.set($event)" /></label>
        <label>hasta <input type="date" [ngModel]="hasta()" (ngModelChange)="hasta.set($event)" /></label>
        <select [ngModel]="area()" (ngModelChange)="area.set($event)" aria-label="Área">
          <option value="">Almacén y Farmacia</option>
          <option value="FARMACIA">Farmacia</option>
          <option value="ALMACEN">Almacén</option>
        </select>
        <input [ngModel]="clave()" (ngModelChange)="clave.set($event)" placeholder="Clave (opcional)" />
        @if (vista() !== 'CLAVE') { <input [ngModel]="lote()" (ngModelChange)="lote.set($event)" placeholder="Lote (opcional)" /> }
        <button type="button" class="export-button" (click)="consultar()" [disabled]="cargando()">{{ cargando() ? 'Consultando…' : 'Consultar' }}</button>
      </div>
      @if (error()) { <div class="message error">{{ error() }}</div> }
      @if (vista() !== 'CLAVE' && (clave() || lote())) {
        <p class="drill">{{ clave() ? 'Clave ' + clave() : '' }}{{ lote() ? ' · lote ' + lote() : '' }}
          <button type="button" class="link-button" (click)="volver()">← Volver al general</button></p>
      }
      @switch (vista()) {
        @case ('CLAVE') {
          <app-vista-graficas>
          <div class="graficas" graficas>
            <app-grafica-barras titulo="Farmacia: piezas caducadas por clave" [filas]="porClave()" [series]="seriePiezas" etiqueta="clave" detalle="descripcion"
              [clicable]="true" (elegir)="verLotes($event)" />
            <app-grafica-barras titulo="Almacén: cajas caducadas por clave" [filas]="porClave()" [series]="serieCajas" etiqueta="clave" detalle="descripcion"
              [clicable]="true" (elegir)="verLotes($event)" />
            <app-grafica-barras titulo="En qué paso va cada baja" [filas]="graficaPaso()" [series]="serieBajas" />
          </div>
          <app-tabla-reporte id="caducados-clave" titulo="Caducados por clave" [periodo]="periodo()" [columnas]="columnasClave"
            [filas]="porClave()" [clicable]="true" [resaltar]="marcarClave" (elegir)="verLotes($event)" vacio="No caducó nada en este periodo." />
          </app-vista-graficas>
        }
        @case ('LOTE') {
          <app-tabla-reporte id="caducados" titulo="Caducados por lote" [periodo]="periodo()" [columnas]="columnasLote"
            [filas]="filasLote()" [resaltar]="marcarLote" (elegirCelda)="celda($event)" vacio="No caducó nada en este periodo." />
        }
        @case ('PACIENTES') {
          <app-tabla-reporte id="caducados-pacientes" titulo="Pacientes a los que se les dio el lote" [periodo]="'Todo lo surtido de ' + (lote() || clave())"
            [columnas]="columnasPacientes" [filas]="filasPacientes()" vacio="Elige un lote (o una clave) para ver a qué pacientes se les dio." />
        }
      }
    </section>
  `,
  styles: [`.counters-row { display: flex; flex-wrap: wrap; gap: 18px; margin: 0 0 12px; font-size: 13px; color: #6f6c68; }
    .drill { margin: 0 0 8px; font-size: 13px; }`],
})
export class CaducadosReporte {
  private readonly api = inject(AuditoriaApi);
  private readonly documentos = inject(DocumentosFirmadosApi);
  readonly pacientes = veePacientes(inject(Session).usuarioActual()?.puesto);
  readonly vista = signal<Vista>('CLAVE');
  readonly desde = signal(mesActual().desde);
  readonly hasta = signal(mesActual().hasta);
  readonly area = filtroGuardado('caducados-reporte', 'area', '');
  readonly clave = signal('');
  readonly lote = signal('');
  readonly datos = signal<Caducado[]>([]);
  readonly partidas = signal<Partida[]>([]);
  readonly firmadas = signal<Record<number, DocumentoFirmado>>({});
  readonly cargando = signal(false);
  readonly error = signal('');
  readonly periodo = signal('');
  readonly marcarClave = (f: Fila) => Number(f['sinActa']) > 0 || Number(f['sinFirma']) > 0 || Number(f['diferencias']) > 0;
  readonly marcarLote = (f: Fila) => f['firmada'] === 'Falta' || !!f['diferencia'] || String(f['paso']).startsWith('El acta se deshizo');

  readonly seriePiezas: Serie[] = [{ id: 'piezas', titulo: 'Piezas' }];
  readonly serieCajas: Serie[] = [{ id: 'cajas', titulo: 'Cajas' }];
  readonly serieBajas: Serie[] = [{ id: 'valor', titulo: 'Bajas' }];
  readonly columnasClave: Columna[] = [
    { id: 'clave', titulo: 'Clave' }, { id: 'descripcion', titulo: 'Medicamento' }, { id: 'lotes', titulo: 'Lotes', numero: true },
    { id: 'piezas', titulo: 'Farmacia (piezas)', numero: true }, { id: 'cajas', titulo: 'Almacén (cajas)', numero: true },
    { id: 'bajas', titulo: 'Bajas', numero: true }, { id: 'sinActa', titulo: 'Falta mandar a Almacén', numero: true },
    { id: 'porRecibir', titulo: 'Almacén no ha recibido', numero: true }, { id: 'sinFirma', titulo: 'Acta sin firmar', numero: true },
    { id: 'diferencias', titulo: 'Con piezas faltantes', numero: true }, { id: 'otroDia', titulo: 'Capturadas otro día', numero: true },
    { id: 'fuentes', titulo: 'Fuente', oculta: true },
  ];
  readonly columnasLote: Columna[] = [
    { id: 'fecha', titulo: 'Fecha de baja' }, { id: 'area', titulo: 'Área' }, { id: 'clave', titulo: 'Clave' },
    { id: 'descripcion', titulo: 'Medicamento', oculta: true }, { id: 'lote', titulo: 'Lote', clic: true }, { id: 'caducidad', titulo: 'Caducidad' },
    { id: 'cantidad', titulo: 'Cantidad' }, { id: 'bajaPor', titulo: 'Dio de baja' }, { id: 'capturadaEn', titulo: 'Capturada el', oculta: true },
    { id: 'motivo', titulo: 'Motivo', oculta: true }, { id: 'origen', titulo: 'Entrada (Intelisis)', oculta: true },
    { id: 'proveedor', titulo: 'Proveedor', oculta: true }, { id: 'fuente', titulo: 'Fuente', oculta: true },
    { id: 'acta', titulo: 'Acta', clic: true }, { id: 'entrego', titulo: 'Entregó el acta' }, { id: 'actaEn', titulo: 'Acta del', oculta: true },
    { id: 'recibio', titulo: 'Recibió en Almacén' }, { id: 'recibidaEn', titulo: 'Recibida el' },
    { id: 'diferencia', titulo: 'Diferencia' }, { id: 'firmada', titulo: 'Firmada' }, { id: 'firmadaPor', titulo: 'Subió el acta firmada', oculta: true },
    { id: 'deshizo', titulo: 'Acta deshecha por', oculta: true }, { id: 'paso', titulo: 'En qué paso va' },
  ];
  readonly columnasPacientes: Columna[] = [
    { id: 'fecha', titulo: 'Fecha' }, { id: 'area', titulo: 'Área' }, { id: 'receta', titulo: 'Receta' }, { id: 'paciente', titulo: 'Paciente' },
    { id: 'expediente', titulo: 'Expediente' }, { id: 'clave', titulo: 'Clave' }, { id: 'lote', titulo: 'Lote' },
    { id: 'piezas', titulo: 'Piezas', numero: true },
  ];

  private readonly filtrados = computed(() => this.datos().filter((c) =>
    (!this.clave().trim() || c.clave === this.clave().trim()) && (!this.lote().trim() || c.lote === this.lote().trim())));

  readonly graficaPaso = computed(() => sumarPor(this.filtrados(), paso));
  readonly porClave = computed<Fila[]>(() => {
    const grupos = new Map<string, Caducado[]>();
    for (const c of this.filtrados()) grupos.set(c.clave, [...(grupos.get(c.clave) ?? []), c]);
    return [...grupos.entries()].map(([clave, l]) => ({
      clave, descripcion: l[0].descripcion, lotes: new Set(l.map((c) => c.lote)).size,
      piezas: l.filter((c) => c.area === 'FARMACIA').reduce((t, c) => t + c.cantidad, 0),
      cajas: l.filter((c) => c.area === 'ALMACEN').reduce((t, c) => t + c.cantidad, 0),
      bajas: l.length, sinActa: l.filter(sinActa).length, porRecibir: l.filter((c) => c.actaEstatus === 'ENVIADA').length,
      sinFirma: l.filter(sinFirma).length, diferencias: l.filter((c) => faltan(c) > 0).length, otroDia: l.filter(otroDia).length,
      fuentes: [...new Set(l.map((c) => c.fuente ?? SIN_FUENTE))].join(', '),
    })).sort((a, b) => b.piezas - a.piezas || b.cajas - a.cajas);
  });

  readonly filasLote = computed<Fila[]>(() => this.filtrados().map((c) => ({
    ...c, fecha: dia(c.fecha), caducidad: dia(c.caducidad), area: c.area === 'ALMACEN' ? 'Almacén' : 'Farmacia',
    cantidad: `${c.cantidad.toLocaleString('es-MX')} ${c.unidad}`,
    acta: c.actaId ? `CAD-${String(c.actaId).padStart(4, '0')}` : null,
    firmada: c.area === 'ALMACEN' ? 'No aplica' : !c.actaId ? 'Sin acta' : c.actaEstatus === 'DESHECHA' ? 'Deshecha' : c.firmada ? 'Sí' : 'Falta',
    fuente: c.fuente ?? SIN_FUENTE,
    capturadaEn: c.area === 'ALMACEN' ? null : `${fechaHora(c.capturadaEn)}${otroDia(c) ? ' (otro día)' : ''}`,
    actaEn: fechaHora(c.actaEn), recibidaEn: fechaHora(c.recibidaEn),
    diferencia: faltan(c) > 0 ? `Faltaron ${faltan(c)} pzs: ${c.motivoDiferencia ?? ''}` : null,
    firmadaPor: c.firmadaPor ? `${c.firmadaPor}, ${fechaHora(c.firmadaEn)}` : null,
    deshizo: c.deshizo ? `${c.deshizo}, ${fechaHora(c.deshechaEn)}: ${c.motivoDeshacer ?? ''}` : null,
    paso: paso(c),
  })));

  readonly filasPacientes = computed<Fila[]>(() => this.partidas().map((p) => ({
    ...p, fecha: fechaHora(p.fecha), area: AREAS[p.area] ?? p.area,
  })));

  readonly totales = computed(() => ({
    farmacia: this.filtrados().filter((c) => c.area === 'FARMACIA').reduce((t, c) => t + c.cantidad, 0),
    almacen: this.filtrados().filter((c) => c.area === 'ALMACEN').reduce((t, c) => t + c.cantidad, 0),
    sinActa: this.filtrados().filter(sinActa).length,
    sinFirma: new Set(this.filtrados().filter(sinFirma).map((c) => c.actaId)).size,
    diferencias: this.filtrados().filter((c) => faltan(c) > 0).length,
    otroDia: this.filtrados().filter(otroDia).length,
  }));

  constructor() {
    this.consultar();
    this.documentos.deTipo('ACTA').subscribe({ next: (m) => this.firmadas.set(m), error: () => this.firmadas.set({}) });
  }

  consultar(): void {
    if (!this.desde() || !this.hasta() || this.desde() > this.hasta()) {
      this.error.set('Elige un periodo válido: la fecha inicial no puede ser después de la final.');
      return;
    }
    this.error.set('');
    this.cargando.set(true);
    this.api.get<Caducado[]>('caducados', { desde: this.desde(), hasta: this.hasta(), area: this.area() }).subscribe({
      next: (l) => { this.datos.set(l); this.periodo.set(periodoTexto(this.desde(), this.hasta())); this.cargando.set(false); },
      error: (e) => { this.error.set(e?.error?.mensaje ?? 'No se pudo consultar el reporte.'); this.cargando.set(false); },
    });
    if (this.vista() === 'PACIENTES') this.cargarPacientes();
  }

  cambiarVista(v: Vista): void {
    this.vista.set(v);
    if (v === 'PACIENTES') this.cargarPacientes();
  }

  verLotes(f: Fila): void {
    this.clave.set(String(f['clave']));
    this.lote.set('');
    this.vista.set('LOTE');
  }

  volver(): void {
    this.clave.set('');
    this.lote.set('');
    this.vista.set('CLAVE');
  }

  celda(e: { fila: Fila; columna: string }): void {
    if (e.columna === 'acta') this.abrirActa(e.fila);
    else if (e.columna === 'lote' && this.pacientes) {
      this.clave.set(String(e.fila['clave']));
      this.lote.set(String(e.fila['lote']));
      this.cambiarVista('PACIENTES');
    }
  }

  /** Todo lo que se surtió de ese lote (o de la clave) a pacientes, desde hace 3 años hasta hoy. */
  private cargarPacientes(): void {
    if (!this.clave().trim() && !this.lote().trim()) {
      this.partidas.set([]);
      return;
    }
    const hoy = new Date();
    const desde = new Date(hoy.getFullYear() - 3, hoy.getMonth(), hoy.getDate() + 1).toLocaleDateString('en-CA');
    this.api.get<Partida[]>('pacientes/desglose', { desde, hasta: hoy.toLocaleDateString('en-CA'), clave: this.clave().trim(), lote: this.lote().trim() })
      .subscribe({ next: (l) => this.partidas.set(l), error: (e) => this.error.set(e?.error?.mensaje ?? 'No se pudieron consultar los pacientes.') });
  }

  abrirActa(fila: Fila): void {
    const doc = this.firmadas()[Number(fila['actaId'])];
    if (doc) this.documentos.abrir(doc);
    else this.error.set(`El acta ${fila['acta']} todavía no tiene su documento firmado: lo sube Almacén al recibirla.`);
  }
}
