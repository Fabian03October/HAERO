import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AuditoriaApi, filtroGuardado } from './auditoria-api';
import { Columna, Fila, TablaReporte } from './tabla-reporte';
import { dia, contadores } from './auditoria-comun';

interface InventarioClave { clave: string; descripcion: string; cajasAlmacen: number; piezasFarmacia: number; piezasPorCaja: number | null; totalPiezas: number | null; lotes: number }
interface LoteEnEstante {
  area: string; folio: string | null; estante: string | null; clave: string; descripcion: string; lote: string; caducidad: string;
  cantidad: number; unidad: string; fuente: string; responsable: string | null;
}

// Inventario para Auditoría: general por clave (lotes sumados; clic para ver sus lotes y estantes) o el censo por estante con su folio. El formato que pide la auditoría está pendiente.
@Component({
  selector: 'app-inventario-auditoria',
  imports: [FormsModule, TablaReporte],
  styleUrls: ['../../almacen/recepcion-almacen/recepcion-comun.css', '../../almacen/despacho/despacho-comun.css', './reportes.css'],
  template: `
    <header class="screen-heading">
      <p class="eyebrow">Auditoría · Solo lectura</p>
      <h1>Inventario</h1>
      <p>La existencia de hoy, general por clave: Almacén en cajas, Farmacia en piezas y el total en piezas, con sus lotes sumados.
        Da clic en una clave para ver sus lotes, en qué estante están (con su folio) y su fuente. "Por estante" es el censo completo en orden de folio.</p>
    </header>
    <div class="message">Pendiente: el formato de inventario que pide la auditoría. Cuando llegue la hoja, este reporte saldrá con esas columnas.</div>
    <section class="card">
      <div class="report-filters">
        <select [ngModel]="vista()" (ngModelChange)="cambiarVista($event)" aria-label="Vista">
          <option value="CLAVE">Por clave</option>
          <option value="ESTANTE">Por estante (folio)</option>
        </select>
        @if (vista() === 'ESTANTE') {
          <select [ngModel]="area()" (ngModelChange)="area.set($event)" aria-label="Área">
            <option value="FARMACIA">Farmacia (piezas)</option>
            <option value="ALMACEN">Almacén (cajas)</option>
          </select>
        }
        <input [ngModel]="buscar()" (ngModelChange)="buscar.set($event)" [placeholder]="vista() === 'ESTANTE' ? 'Folio, estante, clave, medicamento o lote' : 'Clave o medicamento'" />
      </div>
      @if (error()) { <div class="message error">{{ error() }}</div> }
      @if (vista() === 'ESTANTE') {
        <app-tabla-reporte id="inventario-estantes" [titulo]="'Inventario por estante de ' + (area() === 'ALMACEN' ? 'Almacén (cajas)' : 'Farmacia (piezas)')"
          [periodo]="hoy" [columnas]="columnasEstantes" [filas]="filasEstantes()" [resaltar]="sinEstante" [vacio]="cargando() ? 'Cargando…' : 'No hay datos con estos filtros.'" />
      } @else {
      <app-tabla-reporte id="inventario-auditoria" titulo="Inventario por clave" [periodo]="hoy" [columnas]="columnas" [filas]="filas()" [clicable]="true"
        (elegir)="verLotes($event)" />
      @if (elegida()) {
        <p class="drill"><strong>Lotes de {{ elegida() }}</strong> <button type="button" class="link-button" (click)="elegida.set('')">Cerrar</button></p>
        <app-tabla-reporte id="inventario-auditoria-lotes" [titulo]="'Lotes de ' + elegida()" [periodo]="hoy" [columnas]="columnasLotes" [filas]="filasLotes()" />
      }
      }
    </section>
  `,
  styles: [contadores],
})
export class InventarioAuditoria {
  private readonly api = inject(AuditoriaApi);
  readonly hoy = `Al ${new Date().toLocaleDateString('es-MX')}`;
  readonly datos = signal<InventarioClave[]>([]);
  readonly lotes = signal<LoteEnEstante[]>([]);
  readonly estantes = signal<LoteEnEstante[]>([]);
  readonly vista = filtroGuardado<'CLAVE' | 'ESTANTE'>('inventario-auditoria', 'vista', 'CLAVE');
  readonly area = filtroGuardado<'FARMACIA' | 'ALMACEN'>('inventario-auditoria', 'area', 'FARMACIA');
  readonly cargando = signal(false);
  readonly error = signal('');
  readonly sinEstante = (f: Fila) => !f['estante'];
  readonly buscar = signal('');
  readonly elegida = signal('');
  readonly columnas: Columna[] = [
    { id: 'clave', titulo: 'Clave' }, { id: 'descripcion', titulo: 'Medicamento' }, { id: 'lotes', titulo: 'Lotes', numero: true },
    { id: 'cajasAlmacen', titulo: 'Almacén (cajas)', numero: true }, { id: 'piezasFarmacia', titulo: 'Farmacia (piezas)', numero: true },
    { id: 'piezasPorCaja', titulo: 'Piezas por caja' }, { id: 'totalPiezas', titulo: 'Total (piezas)', numero: true },
  ];
  readonly columnasLotes: Columna[] = [
    { id: 'area', titulo: 'Área' }, { id: 'folio', titulo: 'Folio' }, { id: 'estante', titulo: 'Estante' }, { id: 'lote', titulo: 'Lote' },
    { id: 'caducidad', titulo: 'Caducidad' }, { id: 'existencia', titulo: 'Existencia' }, { id: 'fuente', titulo: 'Fuente' }, { id: 'responsable', titulo: 'Responsable' },
  ];
  readonly columnasEstantes: Columna[] = [
    { id: 'folio', titulo: 'Folio' }, { id: 'estante', titulo: 'Estante' }, { id: 'clave', titulo: 'Clave' }, { id: 'descripcion', titulo: 'Medicamento' },
    { id: 'lote', titulo: 'Lote' }, { id: 'caducidad', titulo: 'Caducidad' }, { id: 'cantidad', titulo: 'Existencia', numero: true },
    { id: 'fuente', titulo: 'Fuente' }, { id: 'responsable', titulo: 'Responsable' },
  ];
  readonly filas = computed<Fila[]>(() => {
    const t = this.buscar().trim().toLowerCase();
    return this.datos().filter((r) => !t || `${r.clave} ${r.descripcion}`.toLowerCase().includes(t)).map((r) => ({ ...r }));
  });
  // Cajas y piezas no se suman: la existencia de cada renglón lleva su unidad.
  readonly filasLotes = computed<Fila[]>(() => this.lotes().map((l) => ({
    ...l, caducidad: dia(l.caducidad), area: l.area === 'ALMACEN' ? 'Almacén' : 'Farmacia', existencia: `${l.cantidad.toLocaleString('es-MX')} ${l.unidad}`,
  })));
  readonly filasEstantes = computed<Fila[]>(() => {
    const t = this.buscar().trim().toLowerCase();
    return this.estantes().filter((l) => l.area === this.area()
      && (!t || `${l.folio ?? ''} ${l.estante ?? ''} ${l.clave} ${l.descripcion} ${l.lote}`.toLowerCase().includes(t)))
      .map((l) => ({ ...l, caducidad: dia(l.caducidad) }));
  });

  constructor() {
    if (this.vista() === 'ESTANTE') this.cargarEstantes();
    this.api.get<InventarioClave[]>('transparencia/inventario').subscribe({ next: (l) => this.datos.set(l), error: () => {} });
  }

  cambiarVista(vista: 'CLAVE' | 'ESTANTE'): void {
    this.vista.set(vista);
    if (vista === 'ESTANTE' && !this.estantes().length) this.cargarEstantes();
  }

  private cargarEstantes(): void {
    this.cargando.set(true);
    this.error.set('');
    this.api.get<LoteEnEstante[]>('inventario-estantes').subscribe({
      next: (l) => { this.estantes.set(l); this.cargando.set(false); },
      error: () => { this.error.set('No se pudo cargar el inventario por estante.'); this.cargando.set(false); },
    });
  }

  verLotes(f: Fila): void {
    this.elegida.set(String(f['clave']));
    this.lotes.set([]);
    this.error.set('');
    this.api.get<LoteEnEstante[]>('inventario-estantes', { clave: String(f['clave']) }).subscribe({
      next: (l) => this.lotes.set(l),
      error: () => this.error.set('No se pudieron cargar los lotes de la clave.'),
    });
  }
}
