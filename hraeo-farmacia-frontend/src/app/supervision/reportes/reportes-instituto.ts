import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AuditoriaApi, filtroGuardado } from './auditoria-api';
import { Columna, Fila, TablaReporte } from './tabla-reporte';
import { TransparenciaEstado } from './transparencia-estado';

type Reporte = 'AVANCE' | 'COMPRAS';
const GRUPOS: [string, string][] = [['', 'Todos (010, 020, 030 y 040)'], ['010', '010 · Medicamentos'], ['020', '020 · Vacunas'],
  ['030', '030 · Lácteos'], ['040', '040 · Estupefacientes y psicotrópicos']];

const dia = (f: string | null) => (f ? f.slice(0, 10).split('-').reverse().join('/') : null);
const numero = (n: number | null, decimales = 2) => (n === null || n === undefined ? null : Number(n.toFixed(decimales)));

// HU68: los dos reportes que piden las solicitudes de información pública, con sus columnas llenas desde la copia de Intelisis.
@Component({
  selector: 'app-reportes-instituto',
  imports: [FormsModule, TablaReporte, TransparenciaEstado],
  styleUrls: ['../../almacen/recepcion-almacen/recepcion-comun.css', '../../almacen/despacho/despacho-comun.css', './reportes.css'],
  template: `
    <header class="screen-heading">
      <p class="eyebrow">Transparencia · Solo lectura</p>
      <h1>Reportes para el instituto de transparencia</h1>
      <p>Los dos formatos de las solicitudes de información pública. Si un dato no existe para un renglón, la celda va vacía y el
        reporte se genera de todos modos. El tipo de procedimiento sale del número de contrato (AD, I3P, LP). El fabricante sale del que
        Transparencia captura por lote en «Datos de compra» (Intelisis no lo trae); si no se ha capturado, va vacío. «Del hospital» son
        las compras que Intelisis marca como HRAEO (Ramo 56).</p>
    </header>
    <app-transparencia-estado />

    <section class="card">
      <div class="report-filters">
        <select [ngModel]="reporte()" (ngModelChange)="cambiar($event)" aria-label="Reporte">
          <option value="AVANCE">1 · Avance de contratos vigentes</option>
          <option value="COMPRAS">2 · Compras, entradas y donaciones del mes</option>
        </select>
        @if (reporte() === 'AVANCE') {
          <label>Fecha de corte <input type="date" [ngModel]="corte()" (ngModelChange)="corte.set($event)" /></label>
        } @else {
          <label>Mes <input type="month" [ngModel]="mes()" (ngModelChange)="mes.set($event)" /></label>
          <select [ngModel]="tipoCompra()" (ngModelChange)="tipoCompra.set($event)" aria-label="Tipo de compra">
            <option value="">Compras, entradas y donaciones</option>
            <option value="HOSPITAL">Solo compras del hospital (Ramo 56)</option>
            <option value="CONSOLIDADA">Solo compras consolidadas</option>
          </select>
        }
        <select [ngModel]="grupo()" (ngModelChange)="grupo.set($event)" aria-label="Grupo">
          @for (g of grupos; track g[0]) { <option [value]="g[0]">{{ g[1] }}</option> }
        </select>
        <button type="button" class="export-button" (click)="consultar()" [disabled]="cargando()">{{ cargando() ? 'Consultando…' : 'Consultar' }}</button>
      </div>
      @if (error()) { <div class="message error">{{ error() }}</div> }
      <app-tabla-reporte [id]="'instituto-' + reporte()" [titulo]="titulo()" [periodo]="periodo()" [columnas]="columnas()" [filas]="filas()" />
    </section>
  `,
})
export class ReportesInstituto {
  private readonly api = inject(AuditoriaApi);
  readonly grupos = GRUPOS;
  readonly reporte = filtroGuardado<Reporte>('reportes-instituto', 'reporte', 'AVANCE');
  readonly corte = signal(new Date().toLocaleDateString('en-CA'));
  readonly mes = signal(new Date().toLocaleDateString('en-CA').slice(0, 7));
  readonly grupo = filtroGuardado('reportes-instituto', 'grupo', '');
  readonly tipoCompra = filtroGuardado('reportes-instituto', 'tipoCompra', '');
  readonly filas = signal<Fila[]>([]);
  readonly cargando = signal(false);
  readonly error = signal('');
  readonly periodo = signal('');

  readonly titulo = computed(() => this.reporte() === 'AVANCE' ? 'Avance de contratos vigentes' : 'Compras, entradas y donaciones del mes');
  readonly columnas = computed<Columna[]>(() => this.reporte() === 'AVANCE'
    ? [{ id: 'contrato', titulo: 'Número de contrato' }, { id: 'evento', titulo: 'Número de evento' },
      { id: 'tipoProcedimiento', titulo: 'Tipo de procedimiento' }, { id: 'tipoCompra', titulo: 'Compra', oculta: true },
      { id: 'proveedor', titulo: 'Razón social del proveedor' },
      { id: 'fabricante', titulo: 'Fabricante' }, { id: 'inicio', titulo: 'Fecha de inicio' }, { id: 'termino', titulo: 'Fecha de término' },
      { id: 'avance', titulo: '% de avance' }, { id: 'estado', titulo: 'Estado' }, { id: 'precio', titulo: 'Precio' },
      { id: 'maxima', titulo: 'Cantidad máxima', numero: true }, { id: 'minima', titulo: 'Cantidad mínima', numero: true },
      { id: 'solicitada', titulo: 'Cantidad solicitada', numero: true }, { id: 'atendida', titulo: 'Cantidad atendida', numero: true },
      { id: 'clave', titulo: 'Clave CNIS' }, { id: 'descripcion', titulo: 'Descripción CNIS' },
      { id: 'montoMinimo', titulo: 'Monto mínimo del contrato', oculta: true }, { id: 'montoMaximo', titulo: 'Monto máximo del contrato', oculta: true }]
    : [{ id: 'unidad', titulo: 'Unidad médica o servicio' }, { id: 'mes', titulo: 'Mes de compra o recepción' },
      { id: 'tipoProcedimiento', titulo: 'Tipo de procedimiento' }, { id: 'evento', titulo: 'Número de evento o procedimiento (Compranet)' },
      { id: 'facturaOContrato', titulo: 'Factura o contrato' }, { id: 'proveedor', titulo: 'Proveedor o donante' },
      { id: 'descripcion', titulo: 'Descripción del insumo' }, { id: 'clave', titulo: 'Clave de cuadro básico' }, { id: 'marca', titulo: 'Marca o fabricante' },
      { id: 'piezas', titulo: 'Cantidad de piezas', numero: true }, { id: 'precioUnitario', titulo: 'Precio unitario' },
      { id: 'importe', titulo: 'Importe total', numero: true }, { id: 'tipoCompra', titulo: 'Compra', oculta: true }]);

  constructor() {
    this.consultar();
  }

  cambiar(r: Reporte): void {
    this.reporte.set(r);
    this.filas.set([]);
    this.consultar();
  }

  consultar(): void {
    this.error.set('');
    this.cargando.set(true);
    const fin = (filas: Fila[], periodo: string) => { this.filas.set(filas); this.periodo.set(periodo); this.cargando.set(false); };
    const fallo = (e: { error?: { mensaje?: string } }) => { this.error.set(e?.error?.mensaje ?? 'No se pudo generar el reporte.'); this.cargando.set(false); };
    if (this.reporte() === 'AVANCE') {
      this.api.get<Record<string, unknown>[]>('transparencia/avance-contratos', { corte: this.corte(), grupo: this.grupo() }).subscribe({
        next: (l) => fin(l.map((a) => ({
          ...(a as Fila), inicio: dia(a['inicio'] as string), termino: dia(a['termino'] as string),
          avance: a['avance'] === null ? null : `${a['avance']} %`, precio: numero(a['precio'] as number),
          montoMinimo: numero(a['montoMinimo'] as number), montoMaximo: numero(a['montoMaximo'] as number),
        })), `Corte al ${dia(this.corte())}`),
        error: fallo,
      });
    } else {
      const [anio, mes] = this.mes().split('-');
      this.api.get<Record<string, unknown>[]>('transparencia/compras-mes', { anio, mes: String(Number(mes)), grupo: this.grupo(), tipoCompra: this.tipoCompra() }).subscribe({
        next: (l) => fin(l.map((c) => ({
          ...(c as Fila), piezas: numero(c['piezas'] as number, 0), precioUnitario: numero(c['precioUnitario'] as number, 4),
          importe: numero(c['importe'] as number),
        })), `Mes ${mes}/${anio}`),
        error: fallo,
      });
    }
  }
}
