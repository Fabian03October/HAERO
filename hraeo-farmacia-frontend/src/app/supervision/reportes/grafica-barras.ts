import { Component, computed, input, output, signal } from '@angular/core';
import { Fila } from './tabla-reporte';

export interface Serie { id: string; titulo: string; color?: string }

/** Colores fijos de las gráficas, en este orden: se distinguen también con daltonismo. */
export const AZUL = '#1f78a0';
export const DORADO = '#a57f2c';
export const GUINDA = '#9f2241';
// Dona: en este orden, dos rebanadas vecinas se distinguen también con daltonismo. Nunca más de cinco y "Otras".
const REBANADAS = [GUINDA, AZUL, DORADO, '#7a5bb5', '#3a9f74'];
export const GRIS = '#8a8681';
const MAXIMO = 10;
const TOPES = [5, 10, 20];

export type TipoGrafica = 'barras' | 'columnas' | 'dona';
const TIPOS: [TipoGrafica, string][] = [['barras', 'Barras'], ['columnas', 'Columnas'], ['dona', 'Dona']];

/** Suma (o cuenta, sin valor) los renglones que comparten etiqueta: { etiqueta, valor }. */
export function sumarPor<T>(datos: T[], etiqueta: (d: T) => string | null, valor: (d: T) => number = () => 1): Fila[] {
  const m = new Map<string, number>();
  for (const d of datos) {
    const e = etiqueta(d) ?? 'Sin dato';
    m.set(e, (m.get(e) ?? 0) + valor(d));
  }
  return [...m.entries()].map(([e, v]) => ({ etiqueta: e, valor: v }));
}

/** Barras de mayor a menor (las primeras, según el tope), con el largo de cada parte en % de la barra más grande. */
export function armarBarras(filas: Fila[], series: Serie[], etiqueta: string, detalle: string, tope = MAXIMO) {
  const conValor = filas.map((fila) => {
    const partes = series.map((s) => ({ ...s, valor: Math.max(0, Number(fila[s.id]) || 0) })).filter((p) => p.valor > 0);
    return { fila, etiqueta: String(fila[etiqueta] ?? '—'), detalle: detalle ? String(fila[detalle] ?? '') : '', partes, total: partes.reduce((t, p) => t + p.valor, 0) };
  }).filter((b) => b.total > 0).sort((a, b) => b.total - a.total);
  const mayor = conValor[0]?.total ?? 1;
  return {
    de: conValor.length,
    barras: conValor.slice(0, tope).map((b) => ({
      ...b, partes: b.partes.map((p) => ({ ...p, ancho: (p.valor / mayor) * 100, porcentaje: Math.round((p.valor / b.total) * 100) })),
    })),
  };
}

export interface Rebanada { etiqueta: string; detalle: string; valor: number; porcentaje: number; color: string; inicio: number; fila: Fila | null }

/** Partes de un total: con varias series, una por serie; con una sola, las cinco mayores y "Otras". */
export function armarDona(filas: Fila[], series: Serie[], etiqueta: string, detalle: string): { total: number; partes: Rebanada[] } {
  const num = (f: Fila, id: string) => Math.max(0, Number(f[id]) || 0);
  let partes: Omit<Rebanada, 'porcentaje' | 'inicio'>[];
  if (series.length > 1) {
    partes = series.map((s, i) => ({ etiqueta: s.titulo, detalle: '', valor: filas.reduce((t, f) => t + num(f, s.id), 0), color: s.color ?? REBANADAS[i % 5], fila: null }));
  } else {
    const orden = filas.map((f) => ({ f, v: num(f, series[0].id) })).filter((x) => x.v > 0).sort((a, b) => b.v - a.v);
    // Seis partes caben completas; con más, de la sexta en adelante se juntan.
    const corte = orden.length > 6 ? 5 : 6;
    partes = orden.slice(0, corte).map(({ f, v }, i) => ({ etiqueta: String(f[etiqueta] ?? '—'), detalle: detalle ? String(f[detalle] ?? '') : '', valor: v,
      color: typeof f['color'] === 'string' ? f['color'] : REBANADAS[i] ?? GRIS, fila: f }));
    const resto = orden.slice(corte).reduce((t, x) => t + x.v, 0);
    if (resto) partes.push({ etiqueta: `Otras (${orden.length - corte})`, detalle: '', valor: resto, color: GRIS, fila: null });
  }
  partes = partes.filter((p) => p.valor > 0);
  const total = partes.reduce((t, p) => t + p.valor, 0);
  let inicio = 0;
  return { total, partes: partes.map((p) => {
    const parte = { ...p, porcentaje: (p.valor / total) * 100, inicio };
    inicio += parte.porcentaje;
    return parte;
  }) };
}

/**
 * Gráfica de Supervisión, con los mismos datos que la pantalla ya cargó. Quien la ve elige barras, columnas o dona; la
 * elección se recuerda por gráfica en esta computadora.
 */
@Component({
  selector: 'app-grafica-barras',
  template: `
    @if (datos().barras.length) {
      <figure>
        <figcaption>
          <span class="encabezado"><strong>{{ titulo() }}</strong>
            @if (tipo() !== 'dona' && datos().de > 5) {
              <span class="tipos" role="group" aria-label="Cuántas ver">
                @for (t of topes; track t) { <button type="button" [class.activo]="tope() === t" [attr.aria-pressed]="tope() === t" (click)="tope.set(t)">Top {{ t }}</button> }
              </span>
            }
            <span class="tipos" role="group" aria-label="Tipo de gráfica">
              @for (t of tipos; track t[0]) { <button type="button" [class.activo]="tipo() === t[0]" [attr.aria-pressed]="tipo() === t[0]" (click)="cambiar(t[0])">{{ t[1] }}</button> }
            </span>
          </span>
          @if (tipo() !== 'dona' && datos().de > datos().barras.length) { <small>{{ datos().barras.length }} de {{ datos().de }}; todas están en el desglose.</small> }
          @if (tipo() !== 'dona' && series().length > 1) {
            <span class="leyenda">@for (s of series(); track s.id) { <span><i [style.background]="s.color ?? guinda"></i>{{ s.titulo }}</span> }</span>
          }
        </figcaption>
        @if (tipo() === 'dona') {
          <div class="dona">
            <svg viewBox="0 0 42 42" role="img" [attr.aria-label]="titulo()">
              @for (p of dona().partes; track p.etiqueta) {
                <circle cx="21" cy="21" r="15.9155" fill="none" [attr.stroke]="p.color" stroke-width="7" [attr.stroke-dasharray]="ancho(p) + ' ' + (100 - ancho(p))"
                  [attr.stroke-dashoffset]="25 - p.inicio" [class.clicable]="clicable() && p.fila" (click)="p.fila && pulsar(p.fila)"><title>{{ p.etiqueta }}: {{ n(p.valor) }} ({{ pct(p.porcentaje) }})</title></circle>
              }
              <text x="21" y="21" [style.font-size.px]="dona().total >= 1000000 ? 3.6 : 5">{{ n(dona().total) }}</text><text x="21" y="25" class="chico">total</text>
            </svg>
            <ul>
              @for (p of dona().partes; track p.etiqueta) {
                <li [class.clicable]="clicable() && p.fila" (click)="p.fila && pulsar(p.fila)"><i [style.background]="p.color"></i>
                  <span class="nombre"><span>{{ p.etiqueta }}</span>@if (p.detalle) { <small>{{ p.detalle }}</small> }</span>
                  <b>{{ pct(p.porcentaje) }}</b><small>{{ n(p.valor) }}</small></li>
              }
            </ul>
          </div>
        } @else if (tipo() === 'columnas') {
          <div class="columnas">
            @for (b of datos().barras; track $index) {
              <div class="columna" [attr.tabindex]="clicable() ? 0 : null" [class.clicable]="clicable()" [attr.role]="clicable() ? 'button' : 'group'" [attr.aria-label]="leer(b)" [title]="leer(b)"
                (click)="pulsar(b.fila)" (keydown.enter)="pulsar(b.fila)">
                <b>{{ n(b.total) }}</b>
                <span class="torre">@for (p of b.partes; track p.id) { <i [style.height.%]="p.ancho" [style.background]="p.color ?? guinda"></i> }</span>
                <small>{{ b.etiqueta }}</small>
              </div>
            }
          </div>
        } @else {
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
        }
      </figure>
    } @else {
      <p class="vacia"><strong>{{ titulo() }}</strong><br />Sin datos con estos filtros.</p>
    }
  `,
  styles: [`
    :host { display: block; min-width: 0; }
    .encabezado { display: flex; flex-wrap: wrap; gap: 6px 14px; justify-content: space-between; align-items: center; }
    .tipos { display: inline-flex; border: 1px solid var(--color-border-campo); border-radius: 8px; overflow: hidden; }
    .tipos button { padding: 4px 10px; border: 0; background: var(--color-card); color: var(--color-text-muted); font: inherit; font-size: 11.5px; cursor: pointer; }
    .tipos button.activo { background: var(--color-guinda-suave); color: var(--color-guinda-medio); font-weight: 700; }
    .tipos button:focus-visible { outline: 2px solid var(--color-guinda-medio); outline-offset: -2px; }
    .vacia { margin: 0 0 18px; color: var(--color-text-muted); font-size: 12.5px; line-height: 1.6; }
    .dona { display: flex; flex-wrap: wrap; gap: 14px 22px; align-items: center; }
    .dona svg { width: 170px; flex: none; }
    .dona text { text-anchor: middle; font-size: 5px; font-weight: 700; fill: var(--color-text); }
    .dona text.chico { font-size: 2.6px; font-weight: 400; fill: var(--color-text-muted); }
    .dona ul { flex: 1 1 210px; min-width: 0; margin: 0; padding: 0; list-style: none; }
    .dona li { display: grid; grid-template-columns: 12px 1fr auto auto; gap: 8px; align-items: center; padding: 3px 4px; border-radius: 6px; font-size: 12px; }
    .dona li i { width: 10px; height: 10px; border-radius: 3px; }
    .dona .clicable { cursor: pointer; }
    .dona li.clicable:hover { background: var(--color-bg-suave); }
    .columnas { display: flex; gap: 8px; align-items: flex-end; height: 220px; }
    .columna { flex: 1 1 0; min-width: 0; max-width: 90px; height: 100%; display: grid; grid-template-rows: auto 1fr 40px; gap: 3px; justify-items: center; font-size: 11.5px; border-radius: 6px; }
    .columna.clicable { cursor: pointer; }
    .columna:hover { background: var(--color-bg-suave); }
    .torre { display: flex; flex-direction: column-reverse; gap: 2px; width: min(34px, 80%); min-height: 0; border-bottom: 1px solid var(--color-border); }
    .torre i { flex: none; min-height: 2px; }
    .torre i:last-of-type { border-radius: 4px 4px 0 0; }
    .columna small { max-width: 100%; overflow: hidden; text-align: center; line-height: 1.2; overflow-wrap: anywhere; font-size: 10.5px; }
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
  readonly datos = computed(() => armarBarras(this.filas(), this.series(), this.etiqueta(), this.detalle(), this.tope()));
  readonly dona = computed(() => armarDona(this.filas(), this.series(), this.etiqueta(), this.detalle()));
  readonly n = (v: number) => v.toLocaleString('es-MX');
  readonly pct = (v: number) => (v > 0 && v < 1 ? '< 1 %' : `${Math.round(v)} %`);
  readonly tipos = TIPOS;
  readonly topes = TOPES;
  readonly tope = signal(MAXIMO);
  /** Con qué empieza; vacío = barras. */
  readonly inicial = input<TipoGrafica>('barras');
  private readonly elegido = signal<TipoGrafica | null>(null);
  readonly tipo = computed<TipoGrafica>(() => this.elegido() ?? this.guardado() ?? this.inicial());
  private readonly guardado = computed<TipoGrafica | null>(() => {
    try {
      const v = localStorage.getItem(`grafica.${this.titulo()}`);
      return TIPOS.some((t) => t[0] === v) ? (v as TipoGrafica) : null;
    } catch {
      return null;
    }
  });

  cambiar(tipo: TipoGrafica): void {
    this.elegido.set(tipo);
    try { localStorage.setItem(`grafica.${this.titulo()}`, tipo); } catch { /* sin guardar, vale mientras esté abierta */ }
  }

  /** Un hueco entre rebanadas, salvo que sea una sola. */
  ancho(p: Rebanada): number {
    return this.dona().partes.length === 1 ? 100 : Math.max(0.4, p.porcentaje - 0.8);
  }


  leer(b: { etiqueta: string; detalle: string; partes: { titulo: string; valor: number }[] }): string {
    return `${b.etiqueta} ${b.detalle}: ${b.partes.map((p) => `${p.titulo} ${this.n(p.valor)}`).join(', ')}`;
  }

  pulsar(f: Fila): void {
    if (this.clicable()) this.elegir.emit(f);
  }
}
