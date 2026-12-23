import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { DocumentoFirmado, DocumentosFirmadosApi } from '../../shared/documento-firmado/documentos-firmados-api';
import { AuditoriaApi, SIN_FUENTE, mesActual, periodoTexto, filtroGuardado } from './auditoria-api';
import { Columna, Fila, TablaReporte } from './tabla-reporte';

interface Caducado {
  fecha: string; area: string; clave: string; descripcion: string; lote: string; caducidad: string; cantidad: number; unidad: string;
  origen: string | null; proveedor: string | null; fuente: string; actaId: number | null; actaEstatus: string | null; firmada: boolean;
  bajaPor: string | null; capturadaEn: string | null; motivo: string | null; entrego: string | null; actaEn: string | null;
  recibio: string | null; recibidaEn: string | null; piezasEnviadas: number | null; piezasRecibidas: number | null;
  motivoDiferencia: string | null; firmadaPor: string | null; firmadaEn: string | null; deshizo: string | null;
  deshechaEn: string | null; motivoDeshacer: string | null;
}

const fechaHora = (f: string | null) => (f ? new Date(f).toLocaleString('es-MX', { dateStyle: 'short', timeStyle: 'short' }) : null);

/** En qué paso va el caduco: de la baja en Farmacia hasta el acta firmada en Almacén. */
function paso(c: Caducado): string {
  if (c.area === 'ALMACEN') return 'Baja en Almacén';
  if (!c.actaId) return 'Dado de baja; falta mandarlo a Almacén en un acta';
  if (c.actaEstatus === 'DESHECHA') return 'El acta se deshizo; falta mandarlo en otra';
  if (c.actaEstatus === 'ENVIADA') return 'Enviado a Almacén; falta que lo reciba';
  return c.firmada ? 'Entregado a Almacén con acta firmada' : 'Recibido en Almacén; falta subir el acta firmada';
}

const dia = (f: string) => f.slice(0, 10).split('-').reverse().join('/');

// HU66: lo que caducó, de qué lote, de dónde venía y de qué fuente; con su acta y si ya está firmada (HU61).
@Component({
  selector: 'app-caducados-reporte',
  imports: [FormsModule, TablaReporte],
  styleUrls: ['../../almacen/recepcion-almacen/recepcion-comun.css', '../../almacen/despacho/despacho-comun.css', './reportes.css'],
  template: `
    <header class="screen-heading">
      <p class="eyebrow">Auditoría · Solo lectura</p>
      <h1>Caducados con trazabilidad</h1>
      <p>Lo que caducó en el periodo: de qué lote, de qué entrada de Intelisis y proveedor venía, y de qué fuente. Farmacia en
        piezas, con toda su cadena: quién lo dio de baja y cuándo lo capturó, quién entregó el acta, quién la recibió en Almacén
        y si llegaron todas las piezas, quién subió el acta firmada (da clic en el folio para abrirla) y si el acta se deshizo,
        quién y por qué. Almacén en cajas. En "Columnas" puedes mostrar los pasos que necesites.</p>
    </header>

    <div class="counters-row">
      <span>Farmacia: <strong>{{ totales().farmacia.toLocaleString('es-MX') }}</strong> piezas</span>
      <span>Almacén: <strong>{{ totales().almacen.toLocaleString('es-MX') }}</strong> cajas</span>
      <span>Actas sin documento firmado: <strong>{{ totales().sinFirma }}</strong></span>
      <span>Falta mandar a Almacén: <strong>{{ totales().sinActa }}</strong></span>
      <span>Capturadas otro día: <strong>{{ totales().otroDia }}</strong></span>
    </div>

    <section class="card">
      <div class="report-filters">
        <label>Desde <input type="date" [ngModel]="desde()" (ngModelChange)="desde.set($event)" /></label>
        <label>hasta <input type="date" [ngModel]="hasta()" (ngModelChange)="hasta.set($event)" /></label>
        <select [ngModel]="area()" (ngModelChange)="area.set($event)" aria-label="Área">
          <option value="">Almacén y Farmacia</option>
          <option value="FARMACIA">Farmacia</option>
          <option value="ALMACEN">Almacén</option>
        </select>
        <input [ngModel]="clave()" (ngModelChange)="clave.set($event)" placeholder="Clave (opcional)" />
        <button type="button" class="export-button" (click)="consultar()" [disabled]="cargando()">{{ cargando() ? 'Consultando…' : 'Consultar' }}</button>
      </div>
      @if (error()) { <div class="message error">{{ error() }}</div> }
      <app-tabla-reporte id="caducados" titulo="Caducados con trazabilidad" [periodo]="periodo()" [columnas]="columnas"
        [filas]="filas()" [resaltar]="marcar" (elegirCelda)="abrirActa($event.fila)" vacio="No caducó nada en este periodo." />
    </section>
  `,
  styles: [`.counters-row { display: flex; flex-wrap: wrap; gap: 18px; margin: 0 0 12px; font-size: 13px; color: #6f6c68; }`],
})
export class CaducadosReporte {
  private readonly api = inject(AuditoriaApi);
  private readonly documentos = inject(DocumentosFirmadosApi);
  readonly desde = signal(mesActual().desde);
  readonly hasta = signal(mesActual().hasta);
  readonly area = filtroGuardado('caducados-reporte', 'area', '');
  readonly clave = signal('');
  readonly datos = signal<Caducado[]>([]);
  readonly firmadas = signal<Record<number, DocumentoFirmado>>({});
  readonly cargando = signal(false);
  readonly error = signal('');
  readonly periodo = signal('');
  readonly marcar = (f: Fila) => f['firmada'] === 'Falta' || !!f['diferencia'] || String(f['paso']).startsWith('El acta se deshizo');

  readonly columnas: Columna[] = [
    { id: 'fecha', titulo: 'Fecha de baja' }, { id: 'area', titulo: 'Área' }, { id: 'clave', titulo: 'Clave' },
    { id: 'descripcion', titulo: 'Medicamento', oculta: true }, { id: 'lote', titulo: 'Lote' }, { id: 'caducidad', titulo: 'Caducidad' },
    { id: 'cantidad', titulo: 'Cantidad', numero: true }, { id: 'unidad', titulo: 'Unidad', oculta: true },
    { id: 'bajaPor', titulo: 'Dio de baja' }, { id: 'capturadaEn', titulo: 'Capturada el', oculta: true }, { id: 'motivo', titulo: 'Motivo', oculta: true },
    { id: 'origen', titulo: 'Entrada (Intelisis)', oculta: true }, { id: 'proveedor', titulo: 'Proveedor', oculta: true }, { id: 'fuente', titulo: 'Fuente' },
    { id: 'acta', titulo: 'Acta', clic: true }, { id: 'entrego', titulo: 'Entregó el acta' }, { id: 'actaEn', titulo: 'Acta del', oculta: true },
    { id: 'recibio', titulo: 'Recibió en Almacén' }, { id: 'recibidaEn', titulo: 'Recibida el' },
    { id: 'piezasEnviadas', titulo: 'Piezas enviadas', numero: true, oculta: true }, { id: 'piezasRecibidas', titulo: 'Piezas recibidas', numero: true, oculta: true },
    { id: 'diferencia', titulo: 'Diferencia' }, { id: 'firmada', titulo: 'Firmada' }, { id: 'firmadaPor', titulo: 'Subió el acta firmada', oculta: true },
    { id: 'deshizo', titulo: 'Acta deshecha por', oculta: true }, { id: 'paso', titulo: 'En qué paso va' },
  ];

  readonly filas = computed<Fila[]>(() => this.datos().map((c) => {
    const otroDia = !!c.capturadaEn && c.capturadaEn.slice(0, 10) !== c.fecha.slice(0, 10);
    const faltan = c.piezasEnviadas !== null && c.piezasRecibidas !== null ? c.piezasEnviadas - c.piezasRecibidas : 0;
    return {
      ...c, fecha: dia(c.fecha), caducidad: dia(c.caducidad), area: c.area === 'ALMACEN' ? 'Almacén' : 'Farmacia',
      acta: c.actaId ? `CAD-${String(c.actaId).padStart(4, '0')}` : null,
      firmada: c.area === 'ALMACEN' ? 'No aplica' : !c.actaId ? 'Sin acta' : c.actaEstatus === 'DESHECHA' ? 'Deshecha' : c.firmada ? 'Sí' : 'Falta',
      fuente: c.fuente ?? SIN_FUENTE,
      capturadaEn: c.area === 'ALMACEN' ? null : `${fechaHora(c.capturadaEn)}${otroDia ? ' (otro día)' : ''}`,
      actaEn: fechaHora(c.actaEn), recibidaEn: fechaHora(c.recibidaEn),
      diferencia: faltan > 0 ? `Faltaron ${faltan} pzs: ${c.motivoDiferencia ?? ''}` : null,
      firmadaPor: c.firmadaPor ? `${c.firmadaPor}, ${fechaHora(c.firmadaEn)}` : null,
      deshizo: c.deshizo ? `${c.deshizo}, ${fechaHora(c.deshechaEn)}: ${c.motivoDeshacer ?? ''}` : null,
      paso: paso(c),
    };
  }));
  readonly totales = computed(() => ({
    farmacia: this.datos().filter((c) => c.area === 'FARMACIA').reduce((t, c) => t + c.cantidad, 0),
    almacen: this.datos().filter((c) => c.area === 'ALMACEN').reduce((t, c) => t + c.cantidad, 0),
    sinFirma: new Set(this.datos().filter((c) => c.actaId && c.actaEstatus === 'RECIBIDA' && !c.firmada).map((c) => c.actaId)).size,
    sinActa: this.datos().filter((c) => c.area === 'FARMACIA' && (!c.actaId || c.actaEstatus === 'DESHECHA')).length,
    otroDia: this.datos().filter((c) => c.area === 'FARMACIA' && c.capturadaEn && c.capturadaEn.slice(0, 10) !== c.fecha.slice(0, 10)).length,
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
    this.api.get<Caducado[]>('caducados', { desde: this.desde(), hasta: this.hasta(), area: this.area(), clave: this.clave().trim() }).subscribe({
      next: (l) => { this.datos.set(l); this.periodo.set(periodoTexto(this.desde(), this.hasta())); this.cargando.set(false); },
      error: (e) => { this.error.set(e?.error?.mensaje ?? 'No se pudo consultar el reporte.'); this.cargando.set(false); },
    });
  }

  abrirActa(fila: Fila): void {
    const doc = this.firmadas()[Number(fila['actaId'])];
    if (doc) this.documentos.abrir(doc);
    else this.error.set(`El acta ${fila['acta']} todavía no tiene su documento firmado: lo sube Almacén al recibirla.`);
  }
}
