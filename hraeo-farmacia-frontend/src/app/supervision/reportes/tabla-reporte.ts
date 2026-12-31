import { Component, computed, effect, inject, input, output, signal } from '@angular/core';
import { Paginacion, Paginador } from '../../shared/paginador/paginador';
import { Session } from '../../auth/session';
import { descargarCsv, hoyIso } from '../../shared/csv';
import type { Documento } from '../../almacen/despacho/salidas-registradas/comprobante-salidas';

export interface Columna {
  id: string;
  titulo: string;
  /** Se alinea a la derecha y se suma en el renglón de total. */
  numero?: boolean;
  /** Pesos: siempre con dos decimales. */
  moneda?: boolean;
  /** El valor se puede pulsar (p. ej. un total que abre su detalle): avisa con elegirCelda. */
  clic?: boolean;
  /** Oculta mientras el usuario no elija sus columnas en esta computadora. */
  oculta?: boolean;
}
/** Otra tabla que se descarga junto con esta (en Excel, en su propia hoja). */
export interface Anexo { titulo: string; columnas: Columna[]; filas: Fila[] }
export type Fila = Record<string, string | number | null | undefined>;

/**
 * Tabla común de los reportes de Supervisión (HU62–HU72): columnas que se pueden ocultar (la elección se guarda en
 * esta computadora, HU72 CA1), total de las columnas numéricas y descarga en Excel, PDF y CSV con la fecha y el nombre
 * de quien lo generó (HU72 CA3). El Excel sale del mismo armado que el PDF (shared/reporte-excel).
 */
@Component({
  selector: 'app-tabla-reporte',
  imports: [Paginador],
  styleUrls: ['../../almacen/recepcion-almacen/recepcion-comun.css', '../../almacen/despacho/despacho-comun.css', './reportes.css'],
  template: `
    <div class="tabla-reporte-barra">
      <details class="tabla-reporte-columnas">
        <summary>Columnas ({{ visibles().length }} de {{ columnas().length }})</summary>
        <div>
          @for (c of columnas(); track c.id) {
            <label><input type="checkbox" [checked]="!ocultas().has(c.id)" (change)="alternar(c.id)" /> <span>{{ c.titulo }}</span></label>
          }
        </div>
      </details>
      <button type="button" class="link-button" (click)="alternarTabla()">{{ tablaOculta() ? 'Mostrar tabla' : 'Ocultar tabla' }}</button>
      <span class="tabla-reporte-cuenta">{{ filas().length }} renglones</span>
      <button type="button" class="export-button" [disabled]="!filas().length" (click)="excel()">Excel</button>
      <button type="button" class="export-button" [disabled]="!filas().length" (click)="pdf()">PDF</button>
      <button type="button" class="export-button" [disabled]="!filas().length" (click)="csv()">CSV</button>
    </div>
    @if (!tablaOculta()) {
    <div class="table-wrap">
      <table class="tabla-reporte">
        <thead>
          <tr>@for (c of visibles(); track c.id) { <th [class.number]="c.numero">{{ c.titulo }}</th> }</tr>
        </thead>
        <tbody>
          @for (f of pag.visibles(); track $index) {
            <tr [class.clicable]="clicable()" [class.resaltada]="resaltar()(f)" (click)="clicable() && elegir.emit(f)">
              @for (c of visibles(); track c.id) {
                <td [class.number]="c.numero">
                  @if (c.clic && f[c.id]) {
                    <button type="button" class="link-button" (click)="$event.stopPropagation(); elegirCelda.emit({ fila: f, columna: c.id })">{{ texto(f[c.id], c) }}</button>
                  } @else {
                    {{ texto(f[c.id], c) }}
                  }
                </td>
              }
            </tr>
          } @empty {
            <tr><td [attr.colspan]="visibles().length || 1" class="empty">{{ vacio() }}</td></tr>
          }
        </tbody>
        @if (filas().length && hayNumeros()) {
          <tfoot>
            <tr>
              @for (c of visibles(); track c.id; let i = $index) {
                <td [class.number]="c.numero"><strong>{{ c.numero ? texto(totales()[c.id], c) : i === 0 ? 'Total' : '' }}</strong></td>
              }
            </tr>
          </tfoot>
        }
      </table>
    </div>
    <app-paginador [control]="pag" />
    }
  `,
})
export class TablaReporte {
  /** Nombre del reporte: guarda sus columnas y nombra los archivos. */
  readonly id = input.required<string>();
  readonly titulo = input.required<string>();
  readonly periodo = input('');
  readonly columnas = input.required<Columna[]>();
  readonly filas = input.required<Fila[]>();
  readonly anexos = input<Anexo[]>([]);
  readonly clicable = input(false);
  readonly resaltar = input<(f: Fila) => boolean>(() => false);
  readonly vacio = input('No hay datos con estos filtros.');
  readonly elegir = output<Fila>();
  readonly elegirCelda = output<{ fila: Fila; columna: string }>();

  private readonly session = inject(Session);
  readonly ocultas = signal<Set<string>>(new Set());
  // HU72 CA1: la tabla completa se puede ocultar (sigue descargándose); también se recuerda.
  readonly tablaOculta = signal(false);
  readonly visibles = computed(() => this.columnas().filter((c) => !this.ocultas().has(c.id)));
  readonly hayNumeros = computed(() => this.visibles().some((c) => c.numero));
  readonly totales = computed(() => {
    const t: Record<string, number> = {};
    for (const c of this.columnas()) if (c.numero) t[c.id] = this.filas().reduce((s, f) => s + (Number(f[c.id]) || 0), 0);
    return t;
  });
  readonly pag = new Paginacion(() => this.filas());

  constructor() {
    effect(() => {
      try {
        const guardadas = localStorage.getItem(this.llave());
        this.ocultas.set(new Set(guardadas ? JSON.parse(guardadas) : this.columnas().filter((c) => c.oculta).map((c) => c.id)));
        this.tablaOculta.set(localStorage.getItem(`reporte.${this.id()}.tablaOculta`) === 'true');
      } catch {
        this.ocultas.set(new Set());
      }
    });
  }

  private llave(): string {
    return `reporte.${this.id()}.ocultas`;
  }

  alternar(id: string): void {
    const nuevas = new Set(this.ocultas());
    if (nuevas.has(id)) nuevas.delete(id);
    else nuevas.add(id);
    // Al menos una columna visible.
    if (nuevas.size >= this.columnas().length) return;
    this.ocultas.set(nuevas);
    localStorage.setItem(this.llave(), JSON.stringify([...nuevas]));
  }

  alternarTabla(): void {
    this.tablaOculta.set(!this.tablaOculta());
    localStorage.setItem(`reporte.${this.id()}.tablaOculta`, String(this.tablaOculta()));
  }

  texto(valor: Fila[string], c: Columna): string {
    if (valor === null || valor === undefined || valor === '') return c.numero ? '0' : '—';
    if (typeof valor !== 'number') return valor;
    return c.moneda ? valor.toLocaleString('es-MX', { style: 'currency', currency: 'MXN' }) : valor.toLocaleString('es-MX');
  }

  private generadoPor(): string {
    return this.session.usuarioActual()?.nombreCompleto ?? '';
  }

  private archivo(extension: string): string {
    return `${this.id()}-${hoyIso()}.${extension}`;
  }

  private async armar() {
    const [{ jsPDF }, base] = await Promise.all([import('jspdf'), import('../../almacen/despacho/salidas-registradas/comprobante-salidas')]);
    const doc = new jsPDF({ unit: 'mm', format: 'letter', orientation: 'landscape' }) as Documento;
    const y = base.encabezadoBase(doc, this.titulo(), this.periodo() || hoyIso(), 'Supervisión', await base.cargarLogo());
    const anexos = this.anexos().filter((a) => a.filas.length);
    if (anexos.length) (await import('../../shared/reporte-excel')).nombrarPrimeraHoja(doc, 'General');
    this.dibujar(doc, base, y, this.visibles(), this.filas());
    for (const a of anexos) {
      doc.addPage();
      (await import('../../shared/reporte-excel')).anotar(doc, { tipo: 'hoja', nombre: a.titulo });
      this.dibujar(doc, base, base.encabezadoBase(doc, a.titulo, this.periodo() || hoyIso(), 'Supervisión', await base.cargarLogo()), a.columnas.filter((c) => !c.oculta), a.filas);
    }
    base.pies(doc, new Date(), this.generadoPor());
    return doc;
  }

  private dibujar(doc: Documento, base: typeof import('../../almacen/despacho/salidas-registradas/comprobante-salidas'), y: number, cols: Columna[], filas: Fila[]): void {
    const hayNumeros = cols.some((c) => c.numero);
    const total = (id: string) => filas.reduce((s, f) => s + (Number(f[id]) || 0), 0);
    base.tabla(doc, {
      startY: y + 2,
      margin: { left: base.MARGEN, right: base.MARGEN },
      head: [cols.map((c) => c.titulo)],
      body: filas.map((f) => cols.map((c) => (typeof f[c.id] === 'number' ? f[c.id] : this.texto(f[c.id], c)))) as never,
      foot: hayNumeros ? [cols.map((c, i) => (c.numero ? Math.round(total(c.id) * 100) / 100 : i === 0 ? 'Total' : ''))] as never : undefined,
      ...base.ESTILO_TABLA,
      // Con muchas columnas la letra se achica para que quepan sin cortar las palabras.
      styles: { ...base.ESTILO_TABLA.styles, fontSize: cols.length <= 8 ? 8.5 : cols.length <= 12 ? 7 : cols.length <= 16 ? 6 : 5.2,
        cellPadding: cols.length <= 12 ? 2 : 1.2 },
      footStyles: { fillColor: [246, 233, 237], textColor: [97, 18, 50], fontStyle: 'bold' },
      columnStyles: Object.fromEntries(cols.map((c, i) => [i, c.numero ? { halign: 'right' } : {}])),
    });
  }

  async pdf(): Promise<void> {
    (await this.armar()).save(this.archivo('pdf'));
  }

  async excel(): Promise<void> {
    const { descargarExcel } = await import('../../shared/reporte-excel');
    await descargarExcel(await this.armar(), this.archivo('xlsx'));
  }

  csv(): void {
    const cols = this.visibles();
    descargarCsv(this.archivo('csv'), `${this.titulo()} · ${this.periodo()} · Generado por ${this.generadoPor()} el ${new Date().toLocaleString('es-MX')}`,
      cols.map((c) => c.titulo), this.filas().map((f) => cols.map((c) => f[c.id] ?? null)));
  }
}
