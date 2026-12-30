import { Component, computed, input, output } from '@angular/core';
import { PasoRecorrido } from '../farmacia-api';

/** Lo que el dibujo necesita de una entrega (la fecha ya viene escrita: "24/12/26, 10:15"). */
export interface EntregaCamino {
  fecha: string; paciente: string; expediente: string | null; clave: string; lote: string; piezas: number; folio: string;
  fuente: 'HAERO' | 'Intelisis'; area?: string | null;
}

const MAXIMO_PACIENTES = 8;
const MAXIMO_DIAS = 15;
const areaDe = (e: EntregaCamino) => e.area ?? (e.fuente === 'Intelisis' ? 'Farmacia (Intelisis)' : 'Sin área');
const suma = (l: EntregaCamino[]) => l.reduce((t, e) => t + e.piezas, 0);

function agrupar<T>(lista: T[], llave: (x: T) => string): Map<string, T[]> {
  const m = new Map<string, T[]>();
  for (const x of lista) {
    const g = m.get(llave(x));
    if (g) g.push(x);
    else m.set(llave(x), [x]);
  }
  return m;
}

/** Lote → áreas → pacientes: las áreas y los pacientes que más recibieron, primero. */
export function porArea(entregas: EntregaCamino[]) {
  return [...agrupar(entregas, areaDe)].map(([area, l]) => ({
    area, piezas: suma(l),
    pacientes: [...agrupar(l, (e) => e.expediente ?? e.paciente)].map(([, p]) => ({ entrega: p[0], piezas: suma(p), veces: p.length }))
      .sort((a, b) => b.piezas - a.piezas),
  })).sort((a, b) => b.piezas - a.piezas);
}

/** Paciente → días → lo que recibió, en el orden en que llegan las entregas. */
export function porDia(entregas: EntregaCamino[]) {
  return [...agrupar(entregas, (e) => e.fecha.split(',')[0])].map(([dia, l]) => ({ dia, piezas: suma(l), entregas: l }));
}

/** Trazabilidad dibujada: por lote, de la compra a cada paciente; por paciente, lo que recibió día por día. */
@Component({
  selector: 'app-camino-visual',
  template: `
    @if (porLote()) {
      <ol class="camino">
        @for (p of pasos(); track p.etapa) {
          <li [class.hecho]="!!p.fuente">
            <strong>{{ p.etapa }}</strong>
            <span>{{ p.fecha ?? (p.fuente ? '' : 'Sin datos') }}</span>
            <small>{{ p.detalle }}</small>
          </li>
        }
      </ol>
      @if (areas().length) {
        <p class="baja">↓ {{ n(total()) }} piezas a {{ pacientes() }} {{ pacientes() === 1 ? 'paciente' : 'pacientes' }}</p>
        <div class="areas">
          @for (a of areas(); track a.area) {
            <section>
              <header><strong>{{ a.area }}</strong><span>{{ n(a.piezas) }} pzs</span></header>
              <div class="pista"><i [style.width.%]="(a.piezas / areas()[0].piezas) * 100"></i></div>
              <ul>
                @for (p of a.pacientes.slice(0, maximo); track $index) {
                  <li>
                    @if (sinPacientes()) { <span>{{ p.entrega.paciente }}</span> }
                    @else { <button type="button" title="Ver todo lo que recibió" (click)="verPaciente.emit(p.entrega)">{{ p.entrega.paciente }}</button> }
                    <small>{{ p.veces > 1 ? p.veces + ' entregas' : p.entrega.fecha }}</small><b>{{ n(p.piezas) }}</b>
                  </li>
                }
              </ul>
              @if (a.pacientes.length > maximo) { <small>y {{ a.pacientes.length - maximo }} pacientes más, en la tabla</small> }
            </section>
          }
        </div>
      }
    } @else {
      <ol class="dias">
        @for (d of dias().slice(0, maximoDias); track d.dia) {
          <li>
            <strong>{{ d.dia }}</strong><small>{{ n(d.piezas) }} piezas</small>
            <div class="fichas">
              @for (e of d.entregas; track $index) {
                <button type="button" title="Ver de dónde vino este lote" (click)="verLote.emit(e)">
                  <strong>{{ e.clave }}</strong><span>Lote {{ e.lote }} · {{ n(e.piezas) }} pzs</span><small>{{ area(e) }} · {{ e.folio }}</small>
                </button>
              }
            </div>
          </li>
        }
      </ol>
      @if (dias().length > maximoDias) { <small>y {{ dias().length - maximoDias }} días más, en la tabla</small> }
    }
  `,
  styles: [`
    :host { display: block; font-size: 12px; }
    ol, ul { margin: 0; padding: 0; list-style: none; }
    small { color: var(--color-text-muted); font-size: 11px; }
    button { border: 0; background: none; padding: 0; color: inherit; font: inherit; text-align: left; cursor: pointer; }
    .camino { display: grid; grid-template-columns: repeat(auto-fit, minmax(116px, 1fr)); gap: 10px 26px; }
    .camino li { position: relative; display: grid; align-content: start; gap: 3px; padding: 10px; border: 1px dashed var(--color-border-campo); border-radius: 12px; color: var(--color-text-tenue); }
    .camino li.hecho { border: 1px solid var(--color-guinda-medio); background: var(--color-guinda-suave); color: var(--color-text); }
    .camino li:not(:last-child)::after { content: '→'; position: absolute; right: -20px; top: calc(50% - 10px); color: var(--color-guinda-medio); font-size: 16px; font-weight: 700; }
    .camino strong { color: var(--color-guinda); font-size: 13px; }
    .camino small { overflow-wrap: anywhere; }
    .baja { margin: 14px 0; color: var(--color-guinda); font-size: 14px; font-weight: 700; text-align: center; }
    .areas { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 260px), 1fr)); gap: 14px; }
    .areas section { padding: 12px 14px; border: 1px solid var(--color-border); border-radius: 12px; }
    .areas header { display: flex; justify-content: space-between; gap: 8px; font-size: 13px; }
    .pista { margin: 6px 0 8px; }
    .pista i { display: block; height: 8px; border-radius: 0 4px 4px 0; background: var(--color-guinda-medio); }
    .areas li { display: grid; grid-template-columns: 1fr auto 34px; gap: 8px; padding: 4px 0; border-top: 1px solid var(--color-linea); }
    .areas li b { text-align: right; }
    .areas button:hover { color: var(--color-guinda-medio); text-decoration: underline; }
    .dias > li { position: relative; margin-left: 7px; padding: 0 0 18px 22px; border-left: 2px solid var(--color-guinda-borde); }
    .dias > li::before { content: ''; position: absolute; left: -7px; top: 3px; width: 12px; height: 12px; border-radius: 50%; background: var(--color-guinda-medio); }
    .dias > li > small { margin-left: 8px; }
    .fichas { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 8px; }
    .fichas button { display: grid; gap: 2px; padding: 8px 12px; border: 1px solid var(--color-border); border-radius: 10px; background: var(--color-card); }
    .fichas button:hover { border-color: var(--color-guinda-medio); background: var(--color-guinda-suave); }
  `],
})
export class CaminoVisual {
  readonly porLote = input.required<boolean>();
  readonly pasos = input.required<PasoRecorrido[]>();
  readonly entregas = input.required<EntregaCamino[]>();
  /** Almacén: los pacientes vienen ocultos y no se pueden abrir. */
  readonly sinPacientes = input(false);
  readonly verPaciente = output<EntregaCamino>();
  readonly verLote = output<EntregaCamino>();
  readonly maximo = MAXIMO_PACIENTES;
  readonly maximoDias = MAXIMO_DIAS;
  readonly area = areaDe;
  readonly n = (v: number) => v.toLocaleString('es-MX');
  readonly areas = computed(() => porArea(this.entregas()));
  readonly dias = computed(() => porDia(this.entregas()));
  readonly total = computed(() => suma(this.entregas()));
  readonly pacientes = computed(() => new Set(this.entregas().map((e) => e.expediente ?? e.paciente)).size);
}
