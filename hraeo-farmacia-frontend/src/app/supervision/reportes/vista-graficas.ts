import { Component, input, signal } from '@angular/core';

/** Pantalla de Supervisión: empieza con las gráficas; el botón las cambia por las tablas completas (y sus descargas), y de regreso. */
@Component({
  selector: 'app-vista-graficas',
  template: `
    @if (hay()) {
      <button type="button" class="cambiar" [attr.aria-pressed]="tablas()" (click)="tablas.set(!tablas())">
        {{ tablas() ? '← Volver a las gráficas' : 'Mostrar desglose de información' }}</button>
    }
    <div [style.display]="hay() && !tablas() ? '' : 'none'"><ng-content select="[graficas]" /></div>
    <div [style.display]="!hay() || tablas() ? '' : 'none'"><ng-content /></div>
  `,
  styles: [`
    :host { display: block; min-width: 0; }
    .cambiar { display: block; margin: 0 0 14px auto; padding: 9px 16px; border: 0; border-radius: 10px; background: var(--color-guinda-medio); color: #fff; font: inherit; font-size: 13px; font-weight: 700; cursor: pointer; }
    .cambiar:focus-visible { outline: 2px solid var(--color-guinda-medio); outline-offset: 2px; }
  `],
})
export class VistaGraficas {
  /** false: esa vista no tiene gráficas y se ve la tabla directo. */
  readonly hay = input(true);
  readonly tablas = signal(false);
}
