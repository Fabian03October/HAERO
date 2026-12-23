import { Component, inject, signal } from '@angular/core';
import { AuditoriaApi } from './auditoria-api';

// Aviso común de las pantallas de Transparencia: de cuándo es la copia de Intelisis que se está viendo.
@Component({
  selector: 'app-transparencia-estado',
  styleUrls: ['../../almacen/recepcion-almacen/recepcion-comun.css', '../../almacen/despacho/despacho-comun.css', './reportes.css'],
  template: `
    @if (estado(); as e) {
      @if (e.compras === 0) {
        <div class="message info">Todavía no hay compras copiadas de Intelisis. La copia se hace sola cada 6 horas cuando el
          servidor alcanza a Intelisis; mientras tanto estas columnas salen vacías.</div>
      } @else {
        <p class="card-help">Datos de Intelisis copiados el {{ fecha(e.ultimaCopia) }} ({{ e.compras.toLocaleString('es-MX') }} contratos,
          pedidos y entradas desde 2025). Se actualizan cada 6 horas.</p>
      }
    }
  `,
})
export class TransparenciaEstado {
  readonly estado = signal<{ compras: number; ultimaCopia: string | null } | null>(null);

  constructor() {
    inject(AuditoriaApi).get<{ compras: number; ultimaCopia: string | null }>('transparencia/estado').subscribe({
      next: (e) => this.estado.set(e),
      error: () => this.estado.set(null),
    });
  }

  fecha(f: string | null): string {
    return f ? new Date(f).toLocaleString('es-MX', { dateStyle: 'long', timeStyle: 'short' }) : '—';
  }
}
