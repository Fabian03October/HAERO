import { Component, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { ROL_ETIQUETA, Session } from '../../auth/session';
import { Topbar } from '../../shared/topbar/topbar';
import { Sidebar } from '../../shared/sidebar/sidebar';
import { mensajeDeError } from '../../almacen/almacen-api';
import { FARMACIA_MENU } from '../farmacia-nav';
import { LoteAContar, ResponsablesApi } from './responsables-api';

// HU60: el químico cuenta sus claves (conteo 1, 2 y 3). Solo registra: la existencia no cambia.
@Component({
  selector: 'app-mi-conteo',
  imports: [RouterLink, Topbar, Sidebar],
  templateUrl: './mi-conteo.html',
  styleUrls: ['../panel-farmacia/panel-farmacia.css', '../farmacia-comun.css', './responsables.css'],
})
export class MiConteo {
  protected readonly session = inject(Session);
  protected readonly rolEtiqueta = ROL_ETIQUETA;
  readonly items = FARMACIA_MENU;
  private readonly api = inject(ResponsablesApi);

  readonly lotes = signal<LoteAContar[]>([]);
  readonly cargando = signal(true);
  readonly error = signal('');
  readonly contados = computed(() => this.lotes().filter((l) => l.conteo1 !== null).length);

  constructor() {
    this.api.miConteo().subscribe({
      next: (l) => { this.lotes.set(l); this.cargando.set(false); },
      error: (e) => { this.error.set(mensajeDeError(e, 'No se pudieron cargar tus claves.')); this.cargando.set(false); },
    });
  }

  conteo(l: LoteAContar, n: number): number | null {
    return n === 1 ? l.conteo1 : n === 2 ? l.conteo2 : l.conteo3;
  }

  /** El último conteo capturado contra lo que dice el sistema. */
  diferencia(l: LoteAContar): number | null {
    const ultimo = l.conteo3 ?? l.conteo2 ?? l.conteo1;
    return ultimo === null ? null : ultimo - l.sistema;
  }

  guardar(l: LoteAContar, n: number, valor: string): void {
    if (valor.trim() === '') return;
    const cantidad = Number(valor);
    if (!Number.isInteger(cantidad) || cantidad < 0) {
      this.error.set('Escribe piezas enteras (0 o más).');
      return;
    }
    if (cantidad === this.conteo(l, n)) return;
    this.error.set('');
    this.api.contar(l.loteId, n, cantidad).subscribe({
      next: (nuevo) => this.lotes.set(this.lotes().map((x) => (x.loteId === nuevo.loteId ? nuevo : x))),
      error: (e) => this.error.set(mensajeDeError(e, 'No se pudo guardar el conteo.')),
    });
  }
}
