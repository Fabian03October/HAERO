import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { NgTemplateOutlet } from '@angular/common';
import { AlmacenApi, CitaProveedor, EstadoCita, PartidaCita, mensajeDeError } from '../../almacen-api';
import { formatoCaducidad } from '../../solicitudes-almacen';
import { Notificaciones } from '../../../shared/notificaciones/notificaciones';
import { diaLocal } from '../../../shared/fechas';

// Agenda de citas con proveedores: las de hoy arriba y luego las próximas. Cada cita dice qué orden de suministro
// debe entregar y avisa si el pedido o alguna partida ya se canceló en Intelisis.
@Component({
  selector: 'app-agenda-proveedores',
  imports: [FormsModule, RouterLink, NgTemplateOutlet],
  templateUrl: './agenda-proveedores.html',
  styleUrls: ['../recepcion-comun.css', '../pedidos/pedidos-recepcion.css', './agenda-proveedores.css'],
})
export class AgendaProveedores {
  private readonly api = inject(AlmacenApi);
  private readonly notificaciones = inject(Notificaciones);
  protected readonly fecha = formatoCaducidad;

  readonly citas = signal<CitaProveedor[]>([]);
  readonly cargando = signal(false);
  readonly error = signal('');
  readonly verAtendidas = signal(false);

  private readonly hoy = diaLocal();
  private readonly visibles = computed(() => this.citas().filter((c) => this.verAtendidas() || c.estado === 'PENDIENTE'));
  readonly deHoy = computed(() => this.visibles().filter((c) => c.fecha_hora.slice(0, 10) === this.hoy));
  readonly proximas = computed(() => this.visibles().filter((c) => c.fecha_hora.slice(0, 10) > this.hoy));

  // Cita que se está cambiando de día y hora.
  readonly reagendando = signal<number | null>(null);
  nuevaFecha = '';

  constructor() {
    this.cargar();
  }

  cargar(): void {
    this.cargando.set(true);
    this.api.citas(this.hoy).subscribe({
      next: (citas) => {
        this.cargando.set(false);
        this.citas.set(citas);
      },
      error: (error) => {
        this.cargando.set(false);
        this.error.set(mensajeDeError(error, 'No se pudo leer la agenda.'));
      },
    });
  }

  hora(c: CitaProveedor): string {
    return c.fecha_hora.slice(11, 16);
  }

  diaTexto(c: CitaProveedor): string {
    return formatoCaducidad(c.fecha_hora.slice(0, 10));
  }

  pedidoCancelado(c: CitaProveedor): boolean {
    return c.estatus === 'CANCELADO';
  }

  partidaCancelada(p: PartidaCita): boolean {
    return (p.cancelada_intelisis ?? 0) > 0;
  }

  /** Lo que todavía falta que entregue la partida según Intelisis. */
  faltan(p: PartidaCita): number {
    return Math.max(0, p.cantidad_esperada - (p.recibida_intelisis ?? p.cantidad_recibida));
  }

  canceladas(c: CitaProveedor): PartidaCita[] {
    return c.partidas.filter((p) => this.partidaCancelada(p));
  }

  marcar(c: CitaProveedor, estado: EstadoCita): void {
    this.api.actualizarCita(c.id, { estado }).subscribe({
      next: () => {
        this.citas.update((lista) => lista.map((x) => (x.id === c.id ? { ...x, estado } : x)));
        this.notificaciones.exito(estado === 'LLEGO' ? 'Llegó el proveedor' : estado === 'CANCELADA' ? 'Cita cancelada' : 'Cita pendiente', `${c.numero_pedido} · ${c.proveedor}`);
      },
      error: (error) => this.notificaciones.error(mensajeDeError(error, 'No se pudo actualizar la cita.')),
    });
  }

  reagendar(c: CitaProveedor): void {
    this.reagendando.set(c.id);
    this.nuevaFecha = c.fecha_hora;
  }

  guardarFecha(c: CitaProveedor): void {
    if (!this.nuevaFecha) return;
    this.api.actualizarCita(c.id, { fechaHora: this.nuevaFecha }).subscribe({
      next: () => {
        this.reagendando.set(null);
        this.cargar();
        this.notificaciones.exito('Cita cambiada', `${c.numero_pedido}: ${this.nuevaFecha.replace('T', ' a las ')}`);
      },
      error: (error) => this.notificaciones.error(mensajeDeError(error, 'No se pudo cambiar la cita.')),
    });
  }
}
