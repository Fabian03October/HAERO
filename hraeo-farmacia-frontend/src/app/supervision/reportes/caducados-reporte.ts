import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { DocumentoFirmado, DocumentosFirmadosApi } from '../../shared/documento-firmado/documentos-firmados-api';
import { AuditoriaApi, SIN_FUENTE, mesActual, periodoTexto, filtroGuardado } from './auditoria-api';
import { Columna, Fila, TablaReporte } from './tabla-reporte';

interface Caducado {
  fecha: string; area: string; clave: string; descripcion: string; lote: string; caducidad: string; cantidad: number; unidad: string;
  origen: string | null; proveedor: string | null; fuente: string; actaId: number | null; actaEstatus: string | null; firmada: boolean;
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
        piezas, con su acta de caducados (da clic en el folio para abrir el acta firmada); Almacén en cajas.</p>
    </header>

    <div class="counters-row">
      <span>Farmacia: <strong>{{ totales().farmacia.toLocaleString('es-MX') }}</strong> piezas</span>
      <span>Almacén: <strong>{{ totales().almacen.toLocaleString('es-MX') }}</strong> cajas</span>
      <span>Actas sin documento firmado: <strong>{{ totales().sinFirma }}</strong></span>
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
  readonly marcar = (f: Fila) => f['firmada'] === 'Falta';

  readonly columnas: Columna[] = [
    { id: 'fecha', titulo: 'Fecha de baja' }, { id: 'area', titulo: 'Área' }, { id: 'clave', titulo: 'Clave' },
    { id: 'descripcion', titulo: 'Medicamento' }, { id: 'lote', titulo: 'Lote' }, { id: 'caducidad', titulo: 'Caducidad' },
    { id: 'cantidad', titulo: 'Cantidad', numero: true }, { id: 'unidad', titulo: 'Unidad', oculta: true }, { id: 'origen', titulo: 'Entrada (Intelisis)' },
    { id: 'proveedor', titulo: 'Proveedor' }, { id: 'fuente', titulo: 'Fuente' }, { id: 'acta', titulo: 'Acta', clic: true },
    { id: 'firmada', titulo: 'Firmada' },
  ];

  readonly filas = computed<Fila[]>(() => this.datos().map((c) => ({
    ...c, fecha: dia(c.fecha), caducidad: dia(c.caducidad), area: c.area === 'ALMACEN' ? 'Almacén' : 'Farmacia',
    acta: c.actaId ? `CAD-${String(c.actaId).padStart(4, '0')}` : null,
    firmada: c.area === 'ALMACEN' ? 'No aplica' : !c.actaId ? 'Sin acta' : c.firmada ? 'Sí' : 'Falta',
    fuente: c.fuente ?? SIN_FUENTE,
  })));
  readonly totales = computed(() => ({
    farmacia: this.datos().filter((c) => c.area === 'FARMACIA').reduce((t, c) => t + c.cantidad, 0),
    almacen: this.datos().filter((c) => c.area === 'ALMACEN').reduce((t, c) => t + c.cantidad, 0),
    sinFirma: new Set(this.datos().filter((c) => c.actaId && !c.firmada).map((c) => c.actaId)).size,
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
