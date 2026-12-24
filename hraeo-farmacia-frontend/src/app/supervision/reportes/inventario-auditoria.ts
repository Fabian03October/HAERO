import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AuditoriaApi } from './auditoria-api';
import { Columna, Fila, TablaReporte } from './tabla-reporte';
import { dia, contadores } from './auditoria-comun';

interface InventarioClave { clave: string; descripcion: string; cajasAlmacen: number; piezasFarmacia: number; piezasPorCaja: number | null; totalPiezas: number | null; lotes: number }
interface LoteInventario { lote: string; caducidad: string; cajasAlmacen: number; piezasFarmacia: number; fuente: string }

// Inventario para Auditoría: general por clave (lotes sumados) y, al dar clic, sus lotes. El formato que pide la auditoría está pendiente.
@Component({
  selector: 'app-inventario-auditoria',
  imports: [FormsModule, TablaReporte],
  styleUrls: ['../../almacen/recepcion-almacen/recepcion-comun.css', '../../almacen/despacho/despacho-comun.css', './reportes.css'],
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
