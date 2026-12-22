import { Paginacion, Paginador } from '../../shared/paginador/paginador';
import { Component, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { ROL_ETIQUETA, Session } from '../../auth/session';
import { Topbar } from '../../shared/topbar/topbar';
import { Sidebar, ItemMenu } from '../../shared/sidebar/sidebar';
import { ADMIN_MENU } from '../admin-nav';
import { PUESTO_ETIQUETA, TURNO_ETIQUETA, Usuario, UsuariosApi } from '../usuarios-api';
import { Notificaciones } from '../../shared/notificaciones/notificaciones';

@Component({
  selector: 'app-gestion-usuarios',
  imports: [Paginador, RouterLink, Topbar, Sidebar],
  templateUrl: './gestion-usuarios.html',
  styleUrl: './gestion-usuarios.css',
})
export class GestionUsuarios {
  // Por páginas: la lista crece con el tiempo.
  readonly pagUsuarios = new Paginacion(() => this.usuarios());

  private readonly usuariosApi = inject(UsuariosApi);
  private readonly notificaciones = inject(Notificaciones);

  protected readonly session = inject(Session);
  protected readonly rolEtiqueta = ROL_ETIQUETA;
  protected readonly turnoEtiqueta = TURNO_ETIQUETA;
  protected readonly puestoEtiqueta = PUESTO_ETIQUETA;

  readonly items: ItemMenu[] = ADMIN_MENU;

  readonly usuarios = signal<Usuario[]>([]);
  readonly cargando = signal(true);

  constructor() {
    this.cargarUsuarios();
  }

  buscar(nombre: string): void {
    this.cargarUsuarios(nombre);
  }

  async desactivar(usuario: Usuario): Promise<void> {
    const confirmado = await this.notificaciones.confirmar({
      titulo: '¿Desactivar a este usuario?',
      mensaje: `${usuario.nombreCompleto} ya no podrá entrar al sistema. Puedes reactivarlo después.`,
      textoAceptar: 'Sí, desactivar',
    });
    if (!confirmado) return;
    this.usuariosApi.desactivar(usuario.id).subscribe({
      next: () => {
        this.notificaciones.exito('Usuario desactivado', `${usuario.nombreCompleto} ya no puede entrar al sistema.`);
        this.cargarUsuarios();
      },
      error: (err) => this.notificaciones.error(err?.error?.mensaje ?? 'No se pudo desactivar el usuario.'),
    });
  }

  reactivar(usuario: Usuario): void {
    this.usuariosApi.reactivar(usuario.id).subscribe({
      next: () => {
        this.notificaciones.exito('Usuario reactivado', `${usuario.nombreCompleto} puede volver a entrar al sistema.`);
        this.cargarUsuarios();
      },
      error: (err) => this.notificaciones.error(err?.error?.mensaje ?? 'No se pudo reactivar el usuario.'),
    });
  }

  private cargarUsuarios(nombre?: string): void {
    this.cargando.set(true);
    this.usuariosApi.listar(nombre).subscribe({
      next: (usuarios) => {
        this.usuarios.set(usuarios);
        this.cargando.set(false);
      },
      error: () => {
        this.usuarios.set([]);
        this.cargando.set(false);
      },
    });
  }
}
