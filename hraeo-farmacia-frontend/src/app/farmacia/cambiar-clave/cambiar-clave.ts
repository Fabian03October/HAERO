import { Component, effect, inject, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { mensajeDeError } from '../../almacen/almacen-api';
import { BuscadorMedicamento } from '../buscador-medicamento/buscador-medicamento';
import { CambioClave, ClaveHermana, FarmaciaApi } from '../farmacia-api';

/** La clave que eligió Farmacia y si se recuerda para todos. */
export interface ClaveCambiada {
  clave: string;
  nombre: string;
  paraTodos: boolean;
}

/**
 * "Cambiar clave": el médico escribió una clave que no es (paracetamol .00 en vez de .01, o una que no está en el catálogo).
 * Primero las hermanas (misma clave con otra terminación) con sus piezas; si no, cualquiera del catálogo. Solo en
 * Hospitalización se pregunta si es para este paciente o para todos (solo ese día); queda quién, cuándo y por qué.
 */
@Component({
  selector: 'app-cambiar-clave',
  imports: [FormsModule, BuscadorMedicamento],
  templateUrl: './cambiar-clave.html',
  styleUrl: './cambiar-clave.css',
})
export class CambiarClave {
  private readonly api = inject(FarmaciaApi);

  readonly area = input.required<CambioClave['area']>();
  readonly referencia = input.required<string>();
  readonly claveOriginal = input<string | null>(null);
  readonly medicamento = input<string | null>(null);
  // La clave que se está surtiendo ahora (si ya se cambió una vez).
  readonly claveActual = input<string | null>(null);
  // "Solo para este paciente" o "Solo para esta receta".
  readonly soloPara = input('este paciente');
  readonly cambiada = output<ClaveCambiada>();
  readonly cancelar = output<void>();

  readonly hermanas = signal<ClaveHermana[]>([]);
  readonly elegida = signal<{ clave: string; nombre: string } | null>(null);
  readonly paraTodos = signal<boolean | null>(null);
  readonly motivo = signal('');
  // Motivos frecuentes: un toque y listo (también se puede escribir otro o dejarlo vacío).
  readonly motivosRapidos = ['Error del médico en la clave', 'No hay existencia de la clave indicada', 'Misma presentación con otra clave', 'Llegó sin clave del catálogo'];
  readonly guardando = signal(false);
  readonly error = signal<string | null>(null);

  constructor() {
    effect(() => {
      const clave = this.claveOriginal();
      // Si Farmacia ya la cambió, se oculta la actual y se deja la del médico para poder regresar a ella.
      const actual = this.claveActual() || clave;
      if (!clave) return this.hermanas.set([]);
      this.api.clavesHermanas(clave).subscribe({
        next: (lista) => this.hermanas.set(lista.filter((h) => h.clave !== actual)),
        error: () => this.hermanas.set([]),
      });
    });
  }

  guardar(): void {
    const elegida = this.elegida();
    // Solo Hospitalización pregunta "para todos"; Ventanilla y Quimio cambian solo esa receta.
    const paraTodos = this.area() === 'HOSPITALIZACION' ? this.paraTodos() : false;
    const motivo = this.motivo().trim();
    if (!elegida) return this.error.set('Elige la clave correcta.');
    if (paraTodos === null) return this.error.set(`Indica si es solo para ${this.soloPara()} o para todos.`);
    this.error.set(null);
    this.guardando.set(true);
    this.api.cambiarClave({
      area: this.area(), referencia: this.referencia(), claveOriginal: this.claveOriginal(), medicamento: this.medicamento(),
      claveNueva: elegida.clave, paraTodos, motivo,
    }).subscribe({
      next: () => {
        this.guardando.set(false);
        this.cambiada.emit({ ...elegida, paraTodos });
      },
      error: (e) => {
        this.guardando.set(false);
        this.error.set(mensajeDeError(e, 'No se pudo cambiar la clave.'));
      },
    });
  }
}
