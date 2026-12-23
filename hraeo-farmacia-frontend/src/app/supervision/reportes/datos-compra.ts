import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AuditoriaApi, filtroGuardado } from './auditoria-api';
import { Columna, Fila, TablaReporte } from './tabla-reporte';
import { TransparenciaEstado } from './transparencia-estado';

interface DatosCompraLote {
  clave: string; descripcion: string; lote: string; piezasFarmacia: number; cajasAlmacen: number; entrada: string | null; fechaEntrada: string | null;
  factura: string | null; noProcedimiento: string | null; tipoProcedimiento: string | null; tipoCompra: string | null; contrato: string | null;
  montoMinimo: number | null; montoMaximo: number | null; clavePresupuestal: string | null; precio: number | null; proveedor: string | null;
  proveedorCorreo: string | null; ordenSuministro: string | null; fuente: string | null; revisar: string;
}

const pesos = (n: number | null) => (n === null || n === undefined ? null : n.toLocaleString('es-MX', { style: 'currency', currency: 'MXN' }));

// HU67: datos del contrato y de la compra de cada lote, guardados en SICOMED; lo incompleto o raro se marca para revisar.
@Component({
  selector: 'app-datos-compra',
  imports: [FormsModule, TablaReporte, TransparenciaEstado],
  styleUrls: ['../../almacen/recepcion-almacen/recepcion-comun.css', '../../almacen/despacho/despacho-comun.css', './reportes.css'],
  template: `
    <header class="screen-heading">
      <p class="eyebrow">Transparencia · Solo lectura</p>
      <h1>Datos de compra por lote</h1>
      <p>Por cada lote con existencia en Almacén o Farmacia: su entrada de compra, factura, procedimiento, contrato y sus montos,
        clave presupuestal, proveedor y orden de suministro. Los renglones marcados tienen algo que revisar en Intelisis.
        Las donaciones (FONSABI, UNOPS) y traspasos no tienen contrato ni factura.</p>
    </header>
    <app-transparencia-estado />

    <section class="card">
      <div class="report-filters">
        <input [ngModel]="clave()" (ngModelChange)="clave.set($event)" placeholder="Clave (opcional)" />
        <label><input type="checkbox" [ngModel]="soloRevisar()" (ngModelChange)="soloRevisar.set($event)" /> Solo los que hay que revisar</label>
        <button type="button" class="export-button" (click)="consultar()" [disabled]="cargando()">{{ cargando() ? 'Consultando…' : 'Consultar' }}</button>
      </div>
      @if (error()) { <div class="message error">{{ error() }}</div> }
      <app-tabla-reporte id="datos-compra" titulo="Datos de compra por lote" [columnas]="columnas" [filas]="filas()" [resaltar]="marcar" />
    </section>
  `,
})
export class DatosCompra {
  private readonly api = inject(AuditoriaApi);
  readonly clave = signal('');
  readonly soloRevisar = filtroGuardado('datos-compra', 'soloRevisar', false);
  readonly datos = signal<DatosCompraLote[]>([]);
  readonly cargando = signal(false);
  readonly error = signal('');
  readonly marcar = (f: Fila) => !!f['revisar'];

  readonly columnas: Columna[] = [
    { id: 'clave', titulo: 'Clave' }, { id: 'descripcion', titulo: 'Medicamento', oculta: true }, { id: 'lote', titulo: 'Lote' },
    { id: 'piezasFarmacia', titulo: 'Piezas en Farmacia', numero: true, oculta: true }, { id: 'cajasAlmacen', titulo: 'Cajas en Almacén', numero: true, oculta: true },
    { id: 'entrada', titulo: 'Entrada' }, { id: 'fechaEntrada', titulo: 'Fecha' }, { id: 'factura', titulo: 'Factura' },
    { id: 'noProcedimiento', titulo: 'Núm. procedimiento' }, { id: 'tipoProcedimiento', titulo: 'Tipo de procedimiento' },
    { id: 'tipoCompra', titulo: 'Compra' }, { id: 'contrato', titulo: 'Contrato' }, { id: 'montoMinimo', titulo: 'Monto mínimo' },
    { id: 'montoMaximo', titulo: 'Monto máximo' }, { id: 'clavePresupuestal', titulo: 'Clave presupuestal' }, { id: 'precio', titulo: 'Precio' },
    { id: 'proveedor', titulo: 'Proveedor' }, { id: 'proveedorCorreo', titulo: 'Correo del proveedor', oculta: true },
    { id: 'ordenSuministro', titulo: 'Orden de suministro' }, { id: 'fuente', titulo: 'Fuente' }, { id: 'revisar', titulo: 'Revisar' },
  ];

  readonly filas = computed<Fila[]>(() => this.datos()
    .filter((d) => !this.soloRevisar() || d.revisar)
    .map((d) => ({
      ...d, fechaEntrada: d.fechaEntrada ? d.fechaEntrada.split('-').reverse().join('/') : null,
      montoMinimo: pesos(d.montoMinimo), montoMaximo: pesos(d.montoMaximo), precio: pesos(d.precio),
    })));

  constructor() {
    this.consultar();
  }

  consultar(): void {
    this.error.set('');
    this.cargando.set(true);
    this.api.get<DatosCompraLote[]>('transparencia/datos-compra', { clave: this.clave().trim() }).subscribe({
      next: (l) => { this.datos.set(l); this.cargando.set(false); },
      error: (e) => { this.error.set(e?.error?.mensaje ?? 'No se pudo consultar el reporte.'); this.cargando.set(false); },
    });
  }
}
