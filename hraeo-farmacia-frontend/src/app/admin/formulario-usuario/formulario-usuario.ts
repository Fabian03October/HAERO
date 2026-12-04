import { Component, inject, signal } from '@angular/core';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Rol } from '../../auth/session';
import { Turno, UsuariosApi } from '../usuarios-api';
import { Notificaciones } from '../../shared/notificaciones/notificaciones';
import { CampoContrasena } from '../../shared/campo-contrasena/campo-contrasena';

@Component({
  selector: 'app-formulario-usuario',
  imports: [RouterLink, CampoContrasena],
  templateUrl: './formulario-usuario.html',
  styleUrl: './formulario-usuario.css',
})
export class FormularioUsuario {
  private readonly usuariosApi = inject(UsuariosApi);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  private readonly notificaciones = inject(Notificaciones);

  private readonly idParam = this.route.snapshot.paramMap.get('id');
  readonly modoEdicion = this.idParam !== null;

  readonly error = signal<string | null>(null);
  readonly guardando = signal(false);
  readonly cargando = signal(this.modoEdicion);

  readonly nombreCompletoInicial = signal('');
  readonly nombreUsuarioInicial = signal('');
  readonly correoInicial = signal('');
  readonly rolInicial = signal('');
  readonly turnoInicial = signal('');

  constructor() {
    if (this.modoEdicion && this.idParam) {
      this.usuariosApi.obtener(Number(this.idParam)).subscribe({
        next: (usuario) => {
          this.nombreCompletoInicial.set(usuario.nombreCompleto);
          this.nombreUsuarioInicial.set(usuario.nombreUsuario);
          this.correoInicial.set(usuario.correo);
          this.rolInicial.set(usuario.rol);
          this.turnoInicial.set(usuario.turno ?? '');
          this.cargando.set(false);
        },
        error: () => {
          this.error.set('No se pudo cargar el usuario.');
          this.cargando.set(false);
        },
      });
    }
  }

  guardar(nombreCompleto: string, nombreUsuario: string, correo: string, contrasenaTemporal: string, rol: string, turno: string): void {
    if (!rol) {
      this.error.set('Selecciona un rol.');
      return;
    }
    if (!turno) {
      this.error.set('Selecciona un turno.');
      return;
    }

    this.error.set(null);
    this.guardando.set(true);

    const peticion =
      this.modoEdicion && this.idParam
        ? this.usuariosApi.editar(Number(this.idParam), { nombreCompleto, nombreUsuario, correo, rol: rol as Rol, turno: turno as Turno })
        : this.usuariosApi.crear({ nombreCompleto, nombreUsuario, correo, contrasenaTemporal, rol: rol as Rol, turno: turno as Turno });

    peticion.subscribe({
      next: () => {
        if (this.modoEdicion) {
          const cambioRol = rol !== this.rolInicial() || nombreUsuario !== this.nombreUsuarioInicial();
          this.notificaciones.exito(
            'Usuario actualizado',
            cambioRol
              ? `Se guardaron los cambios de ${nombreCompleto}. Si tenía la sesión abierta, se le cerrará para que vuelva a entrar con sus datos nuevos.`
              : `Se guardaron los cambios de ${nombreCompleto}.`,
          );
        }
        else this.notificaciones.exito('Usuario creado', `${nombreCompleto} ya puede entrar como ${nombreUsuario}. Al entrar por primera vez cambiará su contraseña y aceptará las políticas de uso.`);
        this.router.navigateByUrl('/admin/usuarios');
      },
      error: (err) => {
        this.guardando.set(false);
        this.error.set(err?.error?.mensaje ?? 'No se pudo guardar el usuario.');
      },
    });
  }
}
