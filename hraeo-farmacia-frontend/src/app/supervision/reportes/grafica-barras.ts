import { Component, computed, input, output } from '@angular/core';
import { Fila } from './tabla-reporte';

export interface Serie { id: string; titulo: string; color?: string }

/** Colores fijos de las gráficas, en este orden: se distinguen también con daltonismo. */
export const AZUL = '#1f78a0';
export const DORADO = '#a57f2c';
export const GUINDA = '#9f2241';
const MAXIMO = 10;

/** Suma (o cuenta, sin valor) los renglones que comparten etiqueta: { etiqueta, valor }. */
export function sumarPor<T>(datos: T[], etiqueta: (d: T) => string | null, valor: (d: T) => number = () => 1): Fila[] {
  const m = new Map<string, number>();
  for (const d of datos) {
    const e = etiqueta(d) ?? 'Sin dato';
    m.set(e, (m.get(e) ?? 0) + valor(d));
  }
  return [...m.entries()].map(([e, v]) => ({ etiqueta: e, valor: v }));
}

/** Barras de mayor a menor (las 10 primeras), con el largo de cada parte en % de la barra más grande. */
export function armarBarras(filas: Fila[], series: Serie[], etiqueta: string, detalle: string) {
  const conValor = filas.map((fila) => {
    const partes = series.map((s) => ({ ...s, valor: Math.max(0, Number(fila[s.id]) || 0) })).filter((p) => p.valor > 0);
    return { fila, etiqueta: String(fila[etiqueta] ?? '—'), detalle: detalle ? String(fila[detalle] ?? '') : '', partes, total: partes.reduce((t, p) => t + p.valor, 0) };
  }).filter((b) => b.total > 0).sort((a, b) => b.total - a.total);
  const mayor = conValor[0]?.total ?? 1;
  return {
    de: conValor.length,
    barras: conValor.slice(0, MAXIMO).map((b) => ({
      ...b, partes: b.partes.map((p) => ({ ...p, ancho: (p.valor / mayor) * 100, porcentaje: Math.round((p.valor / b.total) * 100) })),
    })),
  };
}

/**
 * Gráfica de barras de Supervisión: va arriba de la tabla, con los mismos datos que la pantalla ya cargó.
 * Con menos de dos barras no sale: un solo dato se lee mejor en la tabla.
 */
@Component({
  selector: 'app-grafica-barras',
  template: `
    @if (datos().barras.length > 1) {
      <figure>
        <figcaption>
          <strong>{{ titulo() }}</strong>
          @if (datos().de > datos().barras.length) { <small>Las {{ datos().barras.length }} mayores de {{ datos().de }}; todas están en la tabla.</small> }
          @if (series().length > 1) {
            <span class="leyenda">@for (s of series(); track s.id) { <span><i [style.background]="s.color ?? guinda"></i>{{ s.titulo }}</span> }</span>
          }
        </figcaption>
        @for (b of datos().barras; track $index) {
          <div class="barra" tabindex="0" [class.clicable]="clicable()" [attr.role]="clicable() ? 'button' : 'group'" [attr.aria-label]="leer(b)"
            (click)="pulsar(b.fila)" (keydown.enter)="pulsar(b.fila)">
            <span class="nombre"><span>{{ b.etiqueta }}</span>@if (b.detalle) { <small>{{ b.detalle }}</small> }</span>
            <span class="pista">
              @for (p of b.partes; track p.id) { <i [style.width.%]="p.ancho" [style.background]="p.color ?? guinda"></i> }
              <b>{{ n(b.total) }}</b>
            </span>
            <span class="globo" aria-hidden="true">
              <strong>{{ b.etiqueta }}</strong>
              @if (b.detalle) { <span>{{ b.detalle }}</span> }
              @for (p of b.partes; track p.id) {
                <span><i [style.background]="p.color ?? guinda"></i>{{ p.titulo }}: <b>{{ n(p.valor) }}</b>@if (series().length > 1) { ({{ p.porcentaje }} %) }</span>
              }
              @if (clicable()) { <small>Clic para ver el detalle</small> }
            </span>
          </div>
        }
      </figure>
    }
  `,
  styles: [`
    :host { display: block; min-width: 0; }
    :host:empty { display: none; }
    figure { max-width: 760px; margin: 0 0 18px; }
    figcaption { display: grid; gap: 4px; margin-bottom: 8px; font-size: 13px; }
    small { color: var(--color-text-muted); font-size: 11.5px; }
    .leyenda { display: flex; flex-wrap: wrap; gap: 4px 14px; font-size: 12px; }
    .leyenda i, .globo i { display: inline-block; width: 10px; height: 10px; margin-right: 6px; border-radius: 3px; }
    .barra { position: relative; display: grid; grid-template-columns: minmax(90px, 38%) 1fr; gap: 10px; align-items: center; padding: 4px 6px; border-radius: 6px; font-size: 12px; }
    .barra:hover, .barra:focus-visible { background: var(--color-bg-suave); }
    .barra:focus-visible { outline: 2px solid var(--color-guinda-medio); }
    .barra.clicable { cursor: pointer; }
    .nombre { display: grid; min-width: 0; }
    .nombre > * { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
    .nombre > :only-child { white-space: normal; }
    .pista { display: flex; gap: 2px; align-items: center; min-width: 0; padding-right: 58px; border-left: 1px solid var(--color-border); }
    .pista i { flex: none; height: 14px; min-width: 2px; }
    .pista i:last-of-type { border-radius: 0 4px 4px 0; }
    .pista b { flex: none; width: 0; padding-left: 4px; white-space: nowrap; font-variant-numeric: tabular-nums; }
    .globo { position: absolute; z-index: 6; right: 0; top: calc(100% - 2px); display: none; gap: 3px; max-width: 320px; padding: 8px 12px;
      border: 1px solid var(--color-border-campo); border-radius: 10px; background: var(--color-card); box-shadow: 0 8px 24px rgb(0 0 0 / 12%); pointer-events: none; }
    .barra:hover .globo, .barra:focus-visible .globo { display: grid; }
  `],
})
export class GraficaBarras {
  readonly titulo = input.required<string>();
  readonly filas = input.required<Fila[]>();
  readonly series = input<Serie[]>([{ id: 'valor', titulo: 'Total' }]);
  readonly etiqueta = input('etiqueta');
  /** Segundo renglón del nombre, p. ej. el medicamento de una clave. */
  readonly detalle = input('');
  readonly clicable = input(false);
  readonly elegir = output<Fila>();
  readonly guinda = GUINDA;
  readonly datos = computed(() => armarBarras(this.filas(), this.series(), this.etiqueta(), this.detalle()));
  readonly n = (v: number) => v.toLocaleString('es-MX');

  leer(b: { etiqueta: string; detalle: string; partes: { titulo: string; valor: number }[] }): string {
    return `${b.etiqueta} ${b.detalle}: ${b.partes.map((p) => `${p.titulo} ${this.n(p.valor)}`).join(', ')}`;
  }

  pulsar(f: Fila): void {
    if (this.clicable()) this.elegir.emit(f);
  }
}
