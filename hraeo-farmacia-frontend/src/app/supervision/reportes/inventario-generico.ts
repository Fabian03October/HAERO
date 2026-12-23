import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AREAS_ENTREGA, AuditoriaApi, ConsumoFuente, mesActual, periodoTexto, filtroGuardado } from './auditoria-api';
import { Columna, Fila, TablaReporte } from './tabla-reporte';

interface InventarioClave { clave: string; descripcion: string; cajasAlmacen: number; piezasFarmacia: number; piezasPorCaja: number | null; totalPiezas: number | null; lotes: number }
interface LoteInventario { lote: string; caducidad: string; cajasAlmacen: number; piezasFarmacia: number; fuente: string }

// HU69: cuánto hay de cada clave (Almacén y Farmacia, clic = sus lotes) y en qué área se usa; sin detalle operativo ni pacientes.
@Component({
  selector: 'app-inventario-generico',
  imports: [FormsModule, TablaReporte],
  styleUrls: ['../../almacen/recepcion-almacen/recepcion-comun.css', '../../almacen/despacho/despacho-comun.css', './reportes.css'],
  template: `
    <header class="screen-heading">
      <p class="eyebrow">Transparencia · Solo lectura</p>
      <h1>Inventario genérico y consumo por área</h1>
      <p>Inventario: existencia de hoy por clave, en Almacén (cajas) y en Farmacia (piezas); da clic en los lotes para verlos.
        Consumo: piezas que Farmacia entregó a cada área en el periodo.</p>
    </header>

    <section class="card">
      <div class="report-filters">
        <select [ngModel]="vista()" (ngModelChange)="vista.set($event); consultar()" aria-label="Vista">
          <option value="INVENTARIO">Inventario genérico</option>
          <option value="CONSUMO">Consumo por área</option>
        </select>
        @if (vista() === 'CONSUMO') {
          <label>Desde <input type="date" [ngModel]="desde()" (ngModelChange)="desde.set($event)" /></label>
          <label>hasta <input type="date" [ngModel]="hasta()" (ngModelChange)="hasta.set($event)" /></label>
        }
        <input [ngModel]="clave()" (ngModelChange)="clave.set($event)" placeholder="Clave (opcional)" />
        <button type="button" class="export-button" (click)="consultar()" [disabled]="cargando()">{{ cargando() ? 'Consultando…' : 'Consultar' }}</button>
      </div>
      @if (error()) { <div class="message error">{{ error() }}</div> }
      @if (vista() === 'INVENTARIO') {
        <app-tabla-reporte id="inventario-generico" titulo="Inventario genérico por clave" [periodo]="hoy" [columnas]="columnasInventario"
          [filas]="inventario()" (elegirCelda)="abrir($event.fila)" />
      } @else {
        <app-tabla-reporte id="consumo-area" titulo="Consumo por área" [periodo]="periodo()" [columnas]="columnasConsumo" [filas]="consumo()" />
      }
    </section>

    @if (vista() === 'INVENTARIO' && lotesDe()) {
      <section class="card">
        <h2>Lotes de {{ lotesDe() }}</h2>
        <app-tabla-reporte id="inventario-lotes" [titulo]="'Lotes de ' + lotesDe()" [periodo]="hoy" [columnas]="columnasLotes" [filas]="lotes()" vacio="Cargando…" />
      </section>
    }
  `,
})
export class InventarioGenerico {
  private readonly api = inject(AuditoriaApi);
  readonly hoy = `Al ${new Date().toLocaleDateString('es-MX')}`;
  readonly vista = filtroGuardado<'INVENTARIO' | 'CONSUMO'>('inventario-generico', 'vista', 'INVENTARIO');
  readonly desde = signal(mesActual().desde);
  readonly hasta = signal(mesActual().hasta);
  readonly clave = signal('');
  readonly inventario = signal<Fila[]>([]);
  readonly datosConsumo = signal<ConsumoFuente[]>([]);
  readonly lotes = signal<Fila[]>([]);
  readonly lotesDe = signal('');
  readonly cargando = signal(false);
  readonly error = signal('');
  readonly periodo = signal('');

  readonly columnasInventario: Columna[] = [
    { id: 'clave', titulo: 'Clave' }, { id: 'descripcion', titulo: 'Medicamento' },
    { id: 'cajasAlmacen', titulo: 'Almacén (cajas)', numero: true }, { id: 'piezasFarmacia', titulo: 'Farmacia (piezas)', numero: true },
    { id: 'piezasPorCaja', titulo: 'Piezas por caja', oculta: true }, { id: 'totalPiezas', titulo: 'Total en piezas', numero: true },
    { id: 'lotes', titulo: 'Lotes', numero: true, clic: true },
  ];
  readonly columnasLotes: Columna[] = [
    { id: 'lote', titulo: 'Lote' }, { id: 'caducidad', titulo: 'Caducidad' }, { id: 'cajasAlmacen', titulo: 'Almacén (cajas)', numero: true },
    { id: 'piezasFarmacia', titulo: 'Farmacia (piezas)', numero: true }, { id: 'fuente', titulo: 'Fuente' },
  ];
  readonly columnasConsumo: Columna[] = [
    { id: 'clave', titulo: 'Clave' }, { id: 'descripcion', titulo: 'Medicamento' },
    ...Object.entries(AREAS_ENTREGA).map(([id, titulo]) => ({ id, titulo, numero: true })),
    { id: 'total', titulo: 'Total', numero: true },
  ];

  /** Las entregas por clave, área y fuente, en una fila por clave con una columna por área. */
  readonly consumo = computed<Fila[]>(() => {
    const filas = new Map<string, Fila>();
    for (const c of this.datosConsumo()) {
      const f = filas.get(c.clave) ?? { clave: c.clave, descripcion: c.descripcion, total: 0, ...Object.fromEntries(Object.keys(AREAS_ENTREGA).map((a) => [a, 0])) };
      f[c.area] = Number(f[c.area] ?? 0) + c.piezas;
      f['total'] = Number(f['total']) + c.piezas;
      filas.set(c.clave, f);
    }
    return [...filas.values()];
  });

  constructor() {
    this.consultar();
  }

  consultar(): void {
    this.error.set('');
    const fallo = (e: { error?: { mensaje?: string } }) => { this.error.set(e?.error?.mensaje ?? 'No se pudo consultar el reporte.'); this.cargando.set(false); };
    if (this.vista() === 'INVENTARIO') {
      this.cargando.set(true);
      this.lotesDe.set('');
      this.api.get<InventarioClave[]>('transparencia/inventario', { clave: this.clave().trim() }).subscribe({
        next: (l) => { this.inventario.set(l as unknown as Fila[]); this.cargando.set(false); },
        error: fallo,
      });
      return;
    }
    if (!this.desde() || !this.hasta() || this.desde() > this.hasta()) {
      this.error.set('Elige un periodo válido: la fecha inicial no puede ser después de la final.');
      return;
    }
    this.cargando.set(true);
    this.api.get<ConsumoFuente[]>('consumo-fuente', { desde: this.desde(), hasta: this.hasta(), clave: this.clave().trim() }).subscribe({
      next: (l) => { this.datosConsumo.set(l); this.periodo.set(periodoTexto(this.desde(), this.hasta())); this.cargando.set(false); },
      error: fallo,
    });
  }

  abrir(fila: Fila): void {
    const clave = String(fila['clave']);
    this.lotesDe.set(clave);
    this.lotes.set([]);
    this.api.get<LoteInventario[]>('transparencia/inventario/lotes', { clave }).subscribe({
      next: (l) => this.lotes.set(l.map((x) => ({ ...x, caducidad: x.caducidad.split('-').reverse().join('/') }))),
      error: (e) => this.error.set(e?.error?.mensaje ?? 'No se pudieron consultar los lotes.'),
    });
  }
}
