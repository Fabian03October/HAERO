import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { forkJoin, of } from 'rxjs';
import { ROL_ETIQUETA, Session } from '../../auth/session';
import { Topbar } from '../../shared/topbar/topbar';
import { Sidebar } from '../../shared/sidebar/sidebar';
import { mensajeDeError } from '../../almacen/almacen-api';
import { FARMACIA_MENU } from '../farmacia-nav';
import { SUPERVISION_MENU } from '../../supervision/supervision-nav';
import { Asignacion, ClaveSinResponsable, ConteoRegistrado, Quimico, ResponsablesApi } from './responsables-api';

// HU59: la jefa de área asigna a cada químico las claves que tiene a su cargo; los demás solo consultan.
@Component({
  selector: 'app-responsables',
  imports: [FormsModule, Topbar, Sidebar],
  templateUrl: './responsables.html',
  styleUrls: ['../panel-farmacia/panel-farmacia.css', '../farmacia-comun.css', './responsables.css'],
})
export class Responsables {
  protected readonly session = inject(Session);
  protected readonly rolEtiqueta = ROL_ETIQUETA;
  readonly items = this.session.usuarioActual()?.rol === 'SUPERVISION' ? SUPERVISION_MENU : FARMACIA_MENU;
  private readonly api = inject(ResponsablesApi);

  readonly puedeAsignar = this.session.usuarioActual()?.rol === 'FARMACIA'
    && ['JEFA_AREA', 'JEFE_GENERAL'].includes(this.session.usuarioActual()?.puesto ?? '');

  readonly asignaciones = signal<Asignacion[]>([]);
  readonly sinResponsable = signal<ClaveSinResponsable[]>([]);
  readonly quimicos = signal<Quimico[]>([]);
  // HU60: conteos de los químicos de los últimos 30 días.
  readonly conteos = signal<ConteoRegistrado[]>([]);
  readonly cargando = signal(true);
  readonly guardando = signal(false);
  readonly error = signal('');
  readonly aviso = signal('');
  readonly filtro = signal('');

  // Formulario de asignación.
  readonly quimicoId = signal<number | null>(null);
  readonly clavesTexto = signal('');
  readonly motivo = signal('');

  readonly porQuimico = computed(() => {
    const f = this.filtro().trim().toLowerCase();
    const grupos = new Map<string, Asignacion[]>();
    for (const a of this.asignaciones()) {
      if (f && !`${a.quimico} ${a.clave} ${a.medicamento}`.toLowerCase().includes(f)) continue;
      grupos.set(a.quimico, [...(grupos.get(a.quimico) ?? []), a]);
    }
    return [...grupos.entries()].map(([quimico, claves]) => ({ quimico, claves }));
  });

  readonly sinResponsableFiltradas = computed(() => {
    const f = this.filtro().trim().toLowerCase();
    return this.sinResponsable().filter((c) => !f || `${c.clave} ${c.medicamento}`.toLowerCase().includes(f));
  });

  constructor() {
    this.cargar();
  }

  cargar(): void {
    this.cargando.set(true);
    // Conteo a ciegas: Farmacia no ve lo contado contra el sistema (el servidor le da 403).
    const conteos = this.session.usuarioActual()?.rol === 'SUPERVISION' ? this.api.conteos() : of([] as ConteoRegistrado[]);
    forkJoin([this.api.asignaciones(), this.api.sinResponsable(), this.api.quimicos(), conteos]).subscribe({
      next: ([a, s, q, c]) => {
        this.conteos.set(c);
        this.asignaciones.set(a);
        this.sinResponsable.set(s);
        this.quimicos.set(q);
        this.cargando.set(false);
      },
      error: (e) => {
        this.error.set(mensajeDeError(e, 'No se pudieron cargar los responsables.'));
        this.cargando.set(false);
      },
    });
  }

  /** Agrega una clave al cuadro de claves por asignar. */
  agregar(clave: string): void {
    const actuales = this.claves();
    if (!actuales.includes(clave)) this.clavesTexto.set([...actuales, clave].join('\n'));
  }

  claves(): string[] {
    return this.clavesTexto().split(/[\s,;]+/).map((c) => c.trim()).filter(Boolean);
  }

  asignar(): void {
    const claves = this.claves();
    if (!claves.length) {
      this.error.set('Escribe o elige al menos una clave.');
      return;
    }
    this.error.set('');
    this.guardando.set(true);
    const id = this.quimicoId();
    const quien = id === null ? 'sin responsable' : this.quimicos().find((q) => q.id === id)?.nombre;
    this.api.asignar(id, claves, this.motivo().trim() || undefined).subscribe({
      next: (n) => {
        this.guardando.set(false);
        this.aviso.set(n ? `Listo: ${n} ${n === 1 ? 'clave quedó' : 'claves quedaron'} ${id === null ? '' : 'a cargo de '}${quien}.` : 'No cambió nada: esas claves ya estaban así.');
        this.clavesTexto.set('');
        this.motivo.set('');
        this.cargar();
      },
      error: (e) => {
        this.guardando.set(false);
        this.error.set(mensajeDeError(e, 'No se pudo asignar.'));
      },
    });
  }

  quitar(a: Asignacion): void {
    this.api.asignar(null, [a.clave]).subscribe({
      next: () => { this.aviso.set(`La clave ${a.clave} quedó sin responsable.`); this.cargar(); },
      error: (e) => this.error.set(mensajeDeError(e, 'No se pudo quitar.')),
    });
  }

  fecha(valor: string): string {
    return new Date(valor).toLocaleDateString('es-MX');
  }
}
