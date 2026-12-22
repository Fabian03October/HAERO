import { Component, ElementRef, computed, inject, signal, viewChild } from '@angular/core';
import { Observable, forkJoin, map } from 'rxjs';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Rol } from '../../auth/session';
import { PUESTO_DESCRIPCION, PUESTO_ETIQUETA, Puesto, Turno, UsuariosApi } from '../usuarios-api';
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

  // HU56: puesto y permisos sueltos (excepciones a lo que trae el puesto).
  readonly puestos = Object.keys(PUESTO_ETIQUETA) as Puesto[];
  readonly puestoEtiqueta = PUESTO_ETIQUETA;
  readonly puestoDescripcion = PUESTO_DESCRIPCION;
  readonly puesto = signal<Puesto>('DESPACHADOR');
  private puestoInicial: Puesto = 'DESPACHADOR';
  readonly catalogoPermisos = signal<{ codigo: string; descripcion: string }[]>([]);
  private readonly paquetes = signal<Partial<Record<Puesto, string[]>>>({});
  readonly delPuesto = computed(() => new Set(this.paquetes()[this.puesto()] ?? []));
  readonly permisos = signal(new Set<string>());
  private permisosIniciales = new Set<string>();
  private readonly campoMotivo = viewChild<ElementRef<HTMLInputElement>>('motivo');

  constructor() {
    if (this.modoEdicion && this.idParam) {
      this.cargarPermisos(Number(this.idParam));
      this.usuariosApi.obtener(Number(this.idParam)).subscribe({
        next: (usuario) => {
          this.nombreCompletoInicial.set(usuario.nombreCompleto);
          this.nombreUsuarioInicial.set(usuario.nombreUsuario);
          this.correoInicial.set(usuario.correo);
          this.rolInicial.set(usuario.rol);
          this.turnoInicial.set(usuario.turno ?? '');
          this.puesto.set(usuario.puesto ?? 'DESPACHADOR');
          this.puestoInicial = this.puesto();
          this.cargando.set(false);
        },
        error: () => {
          this.error.set('No se pudo cargar el usuario.');
          this.cargando.set(false);
        },
      });
    }
  }

  alternarPermiso(codigo: string, marcado: boolean): void {
    const nuevos = new Set(this.permisos());
    if (marcado) nuevos.add(codigo);
    else nuevos.delete(codigo);
    this.permisos.set(nuevos);
  }

  private cargarPermisos(id: number): void {
    forkJoin([this.usuariosApi.catalogoPermisos(), this.usuariosApi.catalogoPuestos(), this.usuariosApi.permisosDe(id)]).subscribe({
      next: ([catalogo, puestos, suyos]) => {
        this.catalogoPermisos.set(Object.entries(catalogo).map(([codigo, descripcion]) => ({ codigo, descripcion })));
        this.paquetes.set(puestos.paquetes);
        this.permisosIniciales = new Set(suyos);
        this.permisos.set(new Set(suyos));
      },
      // Sin el catálogo solo no se muestran los permisos especiales; lo demás se edita igual.
      error: () => this.catalogoPermisos.set([]),
    });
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

    const peticion: Observable<unknown> =
      this.modoEdicion && this.idParam
        ? this.editarConPermisos(Number(this.idParam), { nombreCompleto, nombreUsuario, correo, rol: rol as Rol, turno: turno as Turno, puesto: this.puesto() })
        : this.usuariosApi.crear({ nombreCompleto, nombreUsuario, correo, contrasenaTemporal, rol: rol as Rol, turno: turno as Turno, puesto: this.puesto() });

    peticion.subscribe({
      next: () => {
        if (this.modoEdicion) {
          const cambioRol = rol !== this.rolInicial() || nombreUsuario !== this.nombreUsuarioInicial() || this.puesto() !== this.puestoInicial;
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

  /** Guarda los datos y, si cambiaron, los permisos especiales; los dos con el mismo motivo en la bitácora. */
  private editarConPermisos(id: number, datos: Parameters<UsuariosApi['editar']>[1]): Observable<unknown> {
    const motivo = this.campoMotivo()?.nativeElement.value.trim() || undefined;
    const cambiaron = this.permisos().size !== this.permisosIniciales.size || [...this.permisos()].some((p) => !this.permisosIniciales.has(p));
    const editar = this.usuariosApi.editar(id, { ...datos, motivo });
    return cambiaron ? forkJoin([editar, this.usuariosApi.asignarPermisos(id, [...this.permisos()], motivo)]).pipe(map(([u]) => u)) : editar;
  }
}
