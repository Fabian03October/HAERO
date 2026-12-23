import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Observable } from 'rxjs';
import { mensajeDeError } from '../../almacen/almacen-api';
import { Session } from '../../auth/session';
import { DocumentoFirmado, DocumentosFirmadosApi } from '../../shared/documento-firmado/documentos-firmados-api';
import { AuditoriaApi } from './auditoria-api';
import { Columna, Fila, TablaReporte } from './tabla-reporte';
import { TransparenciaEstado } from './transparencia-estado';

interface LoteCanje {
  clave: string; descripcion: string; lote: string; caducidad: string; cajas: number; piezas: number; ordenSuministro: string | null;
  contrato: string | null; entrada: string | null; fechaEntrada: string | null; proveedor: string | null; proveedorNombre: string | null;
  correo: string | null; contacto: string | null; telefono: string | null;
}
interface ProveedorSinCorreo { proveedor: string; nombre: string; lotes: number; contratos: string | null; correoCapturado: string | null; contacto: string | null; telefono: string | null }
interface CambioContacto { correo: string | null; contacto: string | null; telefono: string | null; motivo: string | null; usuario: string; fecha: string }
export interface DocumentoCanje { id: number; nombre: string; usuario: string; fecha: string }
export interface EtapaCanje { id: number; etapa: string; fechaPactada: string | null; nota: string | null; usuario: string; fecha: string; documentos: DocumentoCanje[] }
export interface ExpedienteCanje {
  id: number; clave: string; descripcion: string; lote: string; caducidad: string | null; proveedor: string | null; proveedorNombre: string | null;
  correo: string | null; contrato: string | null; etapa: string; fechaPactada: string | null; abrio: string; abierto: string;
  canje: { loteNuevo: string; caducidad: string; cajas: number; fecha: string | null; usuario: string | null } | null; etapas: EtapaCanje[];
}

export const ETAPAS: Record<string, string> = {
  EN_GESTION: 'En gestión con el proveedor', FECHA_PACTADA: 'Fecha pactada', RECEPCION_ACTIVADA: 'Recepción activada',
  CERRADO: 'Cerrado (canje recibido)', CANCELADO: 'Cancelado',
};
export const fechaCorta = (d: string | null | undefined) => (d ? d.slice(0, 10).split('-').reverse().join('/') : '');
const fechaHora = (d: string) => new Date(d).toLocaleString('es-MX');
const enMeses = (meses: number) => {
  const d = new Date();
  d.setMonth(d.getMonth() + meses);
  return d.toLocaleDateString('en-CA');
};

/** Abre un documento de la carta canje (se descarga con la sesión). */
export function abrirDocumento(api: DocumentosFirmadosApi, d: DocumentoCanje): void {
  api.abrir({ id: d.id } as DocumentoFirmado);
}

/** HU70 CA5: el reporte del expediente en PDF, con cada etapa, quién, cuándo y sus documentos. */
export async function reporteExpediente(x: ExpedienteCanje, generadoPor: string): Promise<void> {
  const [{ jsPDF }, base] = await Promise.all([import('jspdf'), import('../../almacen/despacho/salidas-registradas/comprobante-salidas')]);
  const doc = new jsPDF({ unit: 'mm', format: 'letter' }) as InstanceType<typeof jsPDF> & { lastAutoTable: { finalY: number } };
  let y = base.encabezadoBase(doc, 'Expediente de carta canje', `EXP-${x.id}`, 'Transparencia', await base.cargarLogo());
  y = base.bloqueDatos(doc, 'Lote', y + 2, [
    ['Clave', `${x.clave} · ${x.descripcion}`], ['Lote', x.lote], ['Caducidad', fechaCorta(x.caducidad)],
    ['Proveedor', x.proveedorNombre ?? x.proveedor ?? ''], ['Correo del contrato', x.correo ?? 'Sin correo'], ['Contrato', x.contrato ?? ''],
    ['Estado', ETAPAS[x.etapa] ?? x.etapa], ['Fecha pactada', fechaCorta(x.fechaPactada)],
    ['Canje recibido', x.canje ? `Lote ${x.canje.loteNuevo}, cad. ${fechaCorta(x.canje.caducidad)}, ${x.canje.cajas} cajas` +
      (x.canje.fecha ? `, ${fechaHora(x.canje.fecha)} por ${x.canje.usuario ?? ''}` : '') : 'Todavía no'],
  ]);
  base.tabla(doc, {
    startY: doc.lastAutoTable.finalY + 6,
    margin: { left: base.MARGEN, right: base.MARGEN },
    head: [['Etapa', 'Fecha', 'Quién', 'Nota', 'Documentos']],
    body: x.etapas.map((e) => [ETAPAS[e.etapa] ?? e.etapa, fechaHora(e.fecha), e.usuario,
      [e.fechaPactada ? `Fecha pactada: ${fechaCorta(e.fechaPactada)}` : '', e.nota ?? ''].filter(Boolean).join('. '),
      e.documentos.map((d) => d.nombre).join(', ')]) as never,
    ...base.ESTILO_TABLA,
  });
  base.pies(doc, new Date(), generadoPor);
  doc.save(`expediente-canje-${x.id}.pdf`);
}

// HU70–HU71: lotes con carta canje por caducar, su expediente por etapas y los proveedores sin correo.
@Component({
  selector: 'app-carta-canje',
  imports: [FormsModule, TablaReporte, TransparenciaEstado],
  styleUrls: ['../../almacen/recepcion-almacen/recepcion-comun.css', '../../almacen/despacho/despacho-comun.css', './reportes.css'],
  template: `
    <header class="screen-heading">
      <p class="eyebrow">Transparencia{{ puede ? '' : ' · Solo lectura' }}</p>
      <h1>Carta canje</h1>
      <p>Los lotes con carta canje (CCC) que van a caducar, con el correo del proveedor del contrato (no el del repartidor).
        Cada canje se lleva en un expediente: en gestión, fecha pactada y recepción activada. Ese día Almacén ve el aviso,
        registra el canje del lote como siempre y sube la factura en 0; con eso el expediente se cierra solo.</p>
    </header>
    <app-transparencia-estado />

    <nav class="report-filters">
      <button type="button" class="export-button" [class.secondary]="vista() !== 'lotes'" (click)="vista.set('lotes')">Lotes por caducar</button>
      <button type="button" class="export-button" [class.secondary]="vista() !== 'expedientes'" (click)="vista.set('expedientes')">
        Expedientes ({{ abiertos() }} abiertos)</button>
      <button type="button" class="export-button" [class.secondary]="vista() !== 'proveedores'" (click)="vista.set('proveedores')">
        Proveedores sin correo ({{ proveedores().length }})</button>
    </nav>
    @if (error()) { <div class="message error">{{ error() }}</div> }
    @if (aviso()) { <div class="message success">{{ aviso() }}</div> }

    @switch (vista()) {
      @case ('lotes') {
        <section class="card">
          <div class="report-filters">
            <label>Caducan hasta <input type="date" [ngModel]="hasta()" (ngModelChange)="hasta.set($event)" /></label>
            <button type="button" class="export-button" (click)="consultarLotes()">Consultar</button>
            @if (puede) { <small>Haz clic en un lote para abrir su expediente.</small> }
          </div>
          @if (elegido(); as l) {
            <div class="card canje-form">
              <strong>Abrir expediente: {{ l.clave }} · lote {{ l.lote }} (cad. {{ fecha(l.caducidad) }})</strong>
              <p>Proveedor: {{ l.proveedorNombre ?? 'sin compra encontrada' }} · Correo: {{ l.correo ?? 'sin correo, captúralo en Proveedores sin correo' }}</p>
              <input [ngModel]="nota()" (ngModelChange)="nota.set($event)" placeholder="Nota (opcional), p. ej. se le escribió al proveedor" />
              <button type="button" class="export-button" (click)="abrir(l)" [disabled]="enviando()">Abrir expediente</button>
              <button type="button" class="export-button secondary" (click)="elegido.set(null)">Cancelar</button>
            </div>
          }
          <app-tabla-reporte id="carta-canje-lotes" titulo="Lotes con carta canje por caducar" [periodo]="'Caducan hasta el ' + fecha(hasta())"
            [columnas]="columnasLotes" [filas]="filasLotes()" [clicable]="puede" [resaltar]="sinCorreo" (elegir)="elegirLote($event)" />
        </section>
      }
      @case ('expedientes') {
        <section class="card">
          @for (x of expedientes(); track x.id) {
            <article class="card expediente" [class.cerrado]="x.etapa === 'CERRADO' || x.etapa === 'CANCELADO'">
              <header>
                <strong>EXP-{{ x.id }} · {{ x.clave }} · lote {{ x.lote }}</strong> — {{ etapas[x.etapa] }}
                @if (x.fechaPactada) { · pactado para el {{ fecha(x.fechaPactada) }} }
                <button type="button" class="link-button" (click)="reporte(x)">Reporte PDF</button>
              </header>
              <p>{{ x.descripcion }} · Caducidad {{ fecha(x.caducidad) }} · {{ x.proveedorNombre ?? x.proveedor ?? 'Proveedor sin identificar' }}
                · {{ x.correo ?? 'sin correo' }} · Contrato {{ x.contrato ?? '—' }}</p>
              @if (x.canje; as c) {
                <p class="ok">Almacén recibió el canje: lote {{ c.loteNuevo }} (cad. {{ fecha(c.caducidad) }}), {{ c.cajas }} cajas
                  @if (c.fecha) { el {{ fechaHora(c.fecha) }} por {{ c.usuario }} }</p>
              }
              <ol>
                @for (e of x.etapas; track e.id) {
                  <li>{{ etapas[e.etapa] }} · {{ fechaHora(e.fecha) }} · {{ e.usuario }}
                    @if (e.fechaPactada) { · para el {{ fecha(e.fechaPactada) }} }
                    @if (e.nota) { · {{ e.nota }} }
                    @for (d of e.documentos; track d.id) { <button type="button" class="link-button" (click)="verDocumento(d)">📎 {{ d.nombre }}</button> }
                    @if (puede && abierta(x)) {
                      <label class="link-button">⬆ Documento<input type="file" accept="application/pdf,image/jpeg,image/png" hidden (change)="subir(e.id, $event)" /></label>
                    }
                  </li>
                }
              </ol>
              @if (puede && abierta(x)) {
                <div class="report-filters">
                  <input type="date" [ngModel]="fechas()[x.id] ?? ''" (ngModelChange)="ponerFecha(x.id, $event)" [min]="hoy" />
                  <input [ngModel]="notas()[x.id] ?? ''" (ngModelChange)="ponerNota(x.id, $event)" placeholder="Nota (opcional)" />
                  <button type="button" class="export-button" (click)="avanzar(x, 'FECHA_PACTADA')" [disabled]="enviando()">
                    {{ x.fechaPactada ? 'Cambiar fecha pactada' : 'Registrar fecha pactada' }}</button>
                  @if (x.etapa === 'FECHA_PACTADA') {
                    <button type="button" class="export-button" (click)="avanzar(x, 'RECEPCION_ACTIVADA')" [disabled]="enviando()">Activar recepción en Almacén</button>
                  }
                  <button type="button" class="export-button secondary" (click)="avanzar(x, 'CANCELADO')" [disabled]="enviando()">Cancelar expediente</button>
                </div>
              }
            </article>
          } @empty {
            <p>No hay expedientes. Ábrelos desde Lotes por caducar.</p>
          }
        </section>
      }
      @case ('proveedores') {
        <section class="card">
          <p>Proveedores de lotes con carta canje que no tienen correo en Intelisis. Lo que se capture aquí se queda en SICOMED
            aunque Intelisis se vuelva a sincronizar.@if (puede) { Haz clic en un proveedor para capturarlo.}</p>
          @if (proveedorElegido(); as p) {
            <div class="card canje-form">
              <strong>{{ p.nombre }} ({{ p.proveedor }})</strong>
              <input type="email" [ngModel]="correo()" (ngModelChange)="correo.set($event)" placeholder="Correo del contrato" />
              <input [ngModel]="contacto()" (ngModelChange)="contacto.set($event)" placeholder="Nombre del contacto" />
              <input [ngModel]="telefono()" (ngModelChange)="telefono.set($event)" placeholder="Teléfono" />
              <select [ngModel]="motivo()" (ngModelChange)="motivo.set($event)">
                <option value="">Motivo (opcional)</option>
                @for (m of motivos; track m) { <option [value]="m">{{ m }}</option> }
              </select>
              <button type="button" class="export-button" (click)="guardarContacto(p)" [disabled]="enviando()">Guardar</button>
              <button type="button" class="export-button secondary" (click)="proveedorElegido.set(null)">Cerrar</button>
              @if (historial().length) {
                <small>Capturas anteriores:</small>
                <ul>
                  @for (h of historial(); track h.fecha) {
                    <li>{{ fechaHora(h.fecha) }} · {{ h.usuario }} · {{ h.correo ?? '—' }} · {{ h.contacto ?? '' }} {{ h.telefono ?? '' }}
                      @if (h.motivo) { · {{ h.motivo }} }</li>
                  }
                </ul>
              }
            </div>
          }
          <app-tabla-reporte id="carta-canje-proveedores" titulo="Proveedores de carta canje sin correo" [columnas]="columnasProveedores"
            [filas]="filasProveedores()" [clicable]="puede" [resaltar]="faltaCaptura" (elegir)="elegirProveedor($event)" />
        </section>
      }
    }
  `,
  styles: `
    .canje-form { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; margin-bottom: 12px; }
    .canje-form strong, .canje-form p { flex-basis: 100%; margin: 0; }
    .expediente { margin-bottom: 12px; }
    .expediente.cerrado { opacity: .75; }
    .expediente ol { margin: 6px 0; padding-left: 20px; }
    .expediente .ok { color: var(--color-success-text); }
    .link-button { margin-left: 6px; cursor: pointer; }
  `,
})
export class CartaCanje {
  private readonly api = inject(AuditoriaApi);
  private readonly docs = inject(DocumentosFirmadosApi);
  private readonly session = inject(Session);
  readonly puede = ['AUXILIAR_TRANSPARENCIA', 'JEFE_GENERAL'].includes(this.session.usuarioActual()?.puesto ?? '');
  readonly etapas = ETAPAS;
  readonly fecha = fechaCorta;
  readonly fechaHora = fechaHora;
  readonly hoy = new Date().toLocaleDateString('en-CA');
  readonly motivos = ['Tomado del contrato', 'Lo dio el proveedor por teléfono', 'Corrección'];

  readonly vista = signal<'lotes' | 'expedientes' | 'proveedores'>('lotes');
  // Almacén canjea lotes con menos de 9 meses de vida (HU18).
  readonly hasta = signal(enMeses(9));
  readonly lotes = signal<LoteCanje[]>([]);
  readonly expedientes = signal<ExpedienteCanje[]>([]);
  readonly proveedores = signal<ProveedorSinCorreo[]>([]);
  readonly elegido = signal<LoteCanje | null>(null);
  readonly nota = signal('');
  readonly fechas = signal<Record<number, string>>({});
  readonly notas = signal<Record<number, string>>({});
  readonly proveedorElegido = signal<ProveedorSinCorreo | null>(null);
  readonly correo = signal('');
  readonly contacto = signal('');
  readonly telefono = signal('');
  readonly motivo = signal('');
  readonly historial = signal<CambioContacto[]>([]);
  readonly enviando = signal(false);
  readonly error = signal('');
  readonly aviso = signal('');
  readonly abiertos = computed(() => this.expedientes().filter((x) => this.abierta(x)).length);
  readonly sinCorreo = (f: Fila) => !f['correo'];
  readonly faltaCaptura = (f: Fila) => !f['correoCapturado'];

  readonly columnasLotes: Columna[] = [
    { id: 'clave', titulo: 'Clave' }, { id: 'descripcion', titulo: 'Medicamento', oculta: true }, { id: 'lote', titulo: 'Lote' },
    { id: 'caducidad', titulo: 'Caducidad' }, { id: 'cajas', titulo: 'Cajas en Almacén', numero: true }, { id: 'piezas', titulo: 'Piezas en Farmacia', numero: true },
    { id: 'contrato', titulo: 'Contrato' }, { id: 'ordenSuministro', titulo: 'Orden de suministro' }, { id: 'entrada', titulo: 'Entrada', oculta: true },
    { id: 'proveedorNombre', titulo: 'Proveedor' }, { id: 'correo', titulo: 'Correo del contrato' }, { id: 'contacto', titulo: 'Contacto', oculta: true },
    { id: 'telefono', titulo: 'Teléfono', oculta: true }, { id: 'expediente', titulo: 'Expediente' },
  ];
  readonly columnasProveedores: Columna[] = [
    { id: 'proveedor', titulo: 'Proveedor' }, { id: 'nombre', titulo: 'Nombre' }, { id: 'lotes', titulo: 'Lotes con carta canje', numero: true },
    { id: 'contratos', titulo: 'Contrato' }, { id: 'correoCapturado', titulo: 'Correo capturado' }, { id: 'contacto', titulo: 'Contacto' },
    { id: 'telefono', titulo: 'Teléfono' },
  ];

  readonly filasLotes = computed<Fila[]>(() => {
    const abiertos = new Map(this.expedientes().filter((x) => this.abierta(x)).map((x) => [`${x.clave}|${x.lote}`, x]));
    return this.lotes().map((l) => {
      const x = abiertos.get(`${l.clave}|${l.lote}`);
      return { ...l, caducidad: fechaCorta(l.caducidad), expediente: x ? `EXP-${x.id} · ${ETAPAS[x.etapa]}` : null, _lote: l } as unknown as Fila;
    });
  });
  readonly filasProveedores = computed<Fila[]>(() => this.proveedores().map((p) => ({ ...p, _p: p }) as unknown as Fila));

  constructor() {
    this.consultarLotes();
    this.cargarExpedientes();
    this.cargarProveedores();
  }

  abierta(x: ExpedienteCanje): boolean {
    return x.etapa !== 'CERRADO' && x.etapa !== 'CANCELADO';
  }

  consultarLotes(): void {
    this.api.get<LoteCanje[]>('transparencia/carta-canje/lotes', { hasta: this.hasta() }).subscribe({
      next: (l) => this.lotes.set(l), error: (e) => this.error.set(mensajeDeError(e, 'No se pudieron consultar los lotes.')),
    });
  }

  private cargarExpedientes(): void {
    this.api.get<ExpedienteCanje[]>('transparencia/carta-canje/expedientes').subscribe({ next: (l) => this.expedientes.set(l), error: () => {} });
  }

  private cargarProveedores(): void {
    this.api.get<ProveedorSinCorreo[]>('transparencia/carta-canje/proveedores-sin-correo').subscribe({ next: (l) => this.proveedores.set(l), error: () => {} });
  }

  elegirLote(f: Fila): void {
    const l = (f as unknown as { _lote: LoteCanje })._lote;
    if (f['expediente']) {
      this.vista.set('expedientes');
      return;
    }
    this.nota.set('');
    this.elegido.set(l);
  }

  abrir(l: LoteCanje): void {
    this.ejecutar(this.api.enviar<ExpedienteCanje>('POST', 'transparencia/carta-canje/expedientes', { clave: l.clave, lote: l.lote, nota: this.nota() }),
      `Se abrió el expediente del lote ${l.lote}.`, () => { this.elegido.set(null); this.vista.set('expedientes'); });
  }

  ponerFecha(id: number, valor: string): void {
    this.fechas.update((m) => ({ ...m, [id]: valor }));
  }

  ponerNota(id: number, valor: string): void {
    this.notas.update((m) => ({ ...m, [id]: valor }));
  }

  avanzar(x: ExpedienteCanje, etapa: string): void {
    const fechaPactada = this.fechas()[x.id] || null;
    const nota = this.notas()[x.id] || null;
    if (etapa === 'FECHA_PACTADA' && !fechaPactada) { this.error.set('Elige la fecha que se pactó con el proveedor.'); return; }
    if (etapa === 'CANCELADO' && !nota) { this.error.set('Escribe en la nota por qué se cancela.'); return; }
    this.ejecutar(this.api.enviar<ExpedienteCanje>('POST', `transparencia/carta-canje/expedientes/${x.id}/etapas`, { etapa, fechaPactada, nota }),
      `EXP-${x.id}: ${ETAPAS[etapa]}.`, () => { this.ponerFecha(x.id, ''); this.ponerNota(x.id, ''); });
  }

  subir(etapaId: number, evento: Event): void {
    const campo = evento.target as HTMLInputElement;
    const archivo = campo.files?.[0];
    campo.value = '';
    if (!archivo) return;
    if (archivo.size > 10 * 1024 * 1024) { this.error.set('El archivo no puede pesar más de 10 MB.'); return; }
    this.ejecutar(this.api.enviar<ExpedienteCanje>('POST', `transparencia/carta-canje/etapas/${etapaId}/documentos`, archivo), 'Se subió el documento.');
  }

  verDocumento(d: DocumentoCanje): void {
    abrirDocumento(this.docs, d);
  }

  reporte(x: ExpedienteCanje): void {
    void reporteExpediente(x, this.session.usuarioActual()?.nombreCompleto ?? '');
  }

  elegirProveedor(f: Fila): void {
    const p = (f as unknown as { _p: ProveedorSinCorreo })._p;
    this.correo.set(p.correoCapturado ?? '');
    this.contacto.set(p.contacto ?? '');
    this.telefono.set(p.telefono ?? '');
    this.motivo.set('');
    this.historial.set([]);
    this.proveedorElegido.set(p);
    this.api.get<CambioContacto[]>(`transparencia/carta-canje/proveedores/${encodeURIComponent(p.proveedor)}/historial`)
      .subscribe({ next: (h) => this.historial.set(h), error: () => {} });
  }

  guardarContacto(p: ProveedorSinCorreo): void {
    this.ejecutar(this.api.enviar<void>('PUT', `transparencia/carta-canje/proveedores/${encodeURIComponent(p.proveedor)}/contacto`,
      { correo: this.correo(), contacto: this.contacto(), telefono: this.telefono(), motivo: this.motivo() }),
      `Se guardó el contacto de ${p.nombre}.`, () => { this.proveedorElegido.set(null); this.consultarLotes(); });
  }

  private ejecutar(peticion: Observable<unknown>, exito: string, despues?: () => void): void {
    this.error.set('');
    this.aviso.set('');
    this.enviando.set(true);
    peticion.subscribe({
      next: () => {
        this.enviando.set(false);
        this.aviso.set(exito);
        despues?.();
        this.cargarExpedientes();
        this.cargarProveedores();
      },
      error: (e) => { this.enviando.set(false); this.error.set(mensajeDeError(e, 'No se pudo guardar.')); },
    });
  }
}
