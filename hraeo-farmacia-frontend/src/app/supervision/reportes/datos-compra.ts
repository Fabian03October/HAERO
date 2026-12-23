import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Session } from '../../auth/session';
import { AuditoriaApi, filtroGuardado } from './auditoria-api';
import { Columna, Fila, TablaReporte } from './tabla-reporte';
import { TransparenciaEstado } from './transparencia-estado';

interface DatosCompraLote {
  clave: string; descripcion: string; lote: string; piezasFarmacia: number; cajasAlmacen: number; entrada: string | null; fechaEntrada: string | null;
  factura: string | null; noProcedimiento: string | null; tipoProcedimiento: string | null; tipoCompra: string | null; contrato: string | null;
  montoMinimo: number | null; montoMaximo: number | null; clavePresupuestal: string | null; precio: number | null; proveedor: string | null;
  proveedorCorreo: string | null; ordenSuministro: string | null; fuente: string | null; revisar: string; fabricante: string | null;
}
interface CambioFabricante { fabricante: string | null; anterior: string | null; motivo: string | null; usuario: string; fecha: string }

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
        Las donaciones (FONSABI, UNOPS) y traspasos no tienen contrato ni factura. El tipo de procedimiento sale del número de contrato
        (AD, I3P, LP); si Intelisis dice otro, se marca para revisar. Intelisis no trae el fabricante:
        @if (puede) { da clic en un lote para capturarlo. } @else { lo captura Transparencia. }</p>
    </header>
    <app-transparencia-estado />

    <section class="card">
      <div class="report-filters">
        <input [ngModel]="clave()" (ngModelChange)="clave.set($event)" placeholder="Clave (opcional)" />
        <label><input type="checkbox" [ngModel]="soloRevisar()" (ngModelChange)="soloRevisar.set($event)" /> Solo los que hay que revisar</label>
        <button type="button" class="export-button" (click)="consultar()" [disabled]="cargando()">{{ cargando() ? 'Consultando…' : 'Consultar' }}</button>
      </div>
      @if (error()) { <div class="message error">{{ error() }}</div> }
      @if (elegido(); as d) {
        <div class="card fabricante-form">
          <strong>Fabricante del lote {{ d.lote }} · {{ d.clave }}</strong>
          <input [ngModel]="fabricante()" (ngModelChange)="fabricante.set($event)" placeholder="Marca o fabricante (vacío = quitarlo)" maxlength="150" />
          <select [ngModel]="motivo()" (ngModelChange)="motivo.set($event)" aria-label="Motivo">
            <option value="">Motivo (opcional)</option>
            @for (m of motivos; track m) { <option [value]="m">{{ m }}</option> }
          </select>
          <button type="button" class="export-button" (click)="guardarFabricante(d)" [disabled]="enviando()">Guardar</button>
          <button type="button" class="export-button secondary" (click)="elegido.set(null)">Cerrar</button>
          @if (historial().length) {
            <small>Capturas anteriores:</small>
            <ul>
              @for (h of historial(); track h.fecha) {
                <li>{{ fechaHora(h.fecha) }} · {{ h.usuario }} · {{ h.fabricante ?? '(lo quitó)' }}@if (h.anterior) { (antes: {{ h.anterior }}) }
                  @if (h.motivo) { · {{ h.motivo }} }</li>
              }
            </ul>
          }
        </div>
      }
      <app-tabla-reporte id="datos-compra" titulo="Datos de compra por lote" [columnas]="columnas" [filas]="filas()" [resaltar]="marcar"
        [clicable]="puede" (elegir)="elegir($event)" />
    </section>
  `,
  styles: [`.fabricante-form { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; margin-bottom: 12px; }
    .fabricante-form input { min-width: 280px; } .fabricante-form ul { width: 100%; margin: 0; font-size: 13px; }`],
})
export class DatosCompra {
  private readonly api = inject(AuditoriaApi);
  // Solo Transparencia y el jefe general capturan el fabricante (el servidor lo vuelve a revisar).
  readonly puede = ['AUXILIAR_TRANSPARENCIA', 'JEFE_GENERAL'].includes(inject(Session).usuarioActual()?.puesto ?? '');
  readonly motivos = ['Viene en la caja', 'Según la factura', 'Según el contrato', 'Corrección'];
  readonly elegido = signal<DatosCompraLote | null>(null);
  readonly fabricante = signal('');
  readonly motivo = signal('');
  readonly historial = signal<CambioFabricante[]>([]);
  readonly enviando = signal(false);
  readonly fechaHora = (f: string) => new Date(f).toLocaleString('es-MX', { dateStyle: 'short', timeStyle: 'short' });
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
    { id: 'ordenSuministro', titulo: 'Orden de suministro' }, { id: 'fuente', titulo: 'Fuente' }, { id: 'fabricante', titulo: 'Fabricante' },
    { id: 'revisar', titulo: 'Revisar' },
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

  elegir(f: Fila): void {
    const d = this.datos().find((x) => x.clave === f['clave'] && x.lote === f['lote']);
    if (!d) return;
    this.elegido.set(d);
    this.fabricante.set(d.fabricante ?? '');
    this.motivo.set('');
    this.historial.set([]);
    this.api.get<CambioFabricante[]>('transparencia/fabricante/historial', { clave: d.clave, lote: d.lote })
      .subscribe({ next: (h) => this.historial.set(h), error: () => {} });
  }

  guardarFabricante(d: DatosCompraLote): void {
    this.enviando.set(true);
    this.error.set('');
    const fabricante = this.fabricante().trim();
    this.api.enviar<void>('PUT', 'transparencia/fabricante', { clave: d.clave, lote: d.lote, fabricante, motivo: this.motivo() }).subscribe({
      next: () => {
        this.datos.set(this.datos().map((x) => (x.clave === d.clave && x.lote === d.lote ? { ...x, fabricante: fabricante || null } : x)));
        this.elegido.set(null);
        this.enviando.set(false);
      },
      error: (e) => { this.error.set(e?.error?.mensaje ?? 'No se pudo guardar el fabricante.'); this.enviando.set(false); },
    });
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
