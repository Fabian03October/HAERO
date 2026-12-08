import { Component, computed, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { RouterLink } from '@angular/router';
import { ROL_ETIQUETA, Rol, Session } from '../../auth/session';
import { Topbar } from '../../shared/topbar/topbar';
import { Sidebar, ItemMenu } from '../../shared/sidebar/sidebar';
import { ADMIN_MENU } from '../admin-nav';
import { AccionBitacora, PanelAdmin as DatosPanel, UsuarioPendiente, UsuariosApi } from '../usuarios-api';

const ACCION_ETIQUETA: Record<AccionBitacora, string> = {
  ALTA: 'dio de alta a',
  EDICION: 'cambió los datos de',
  DESACTIVACION: 'desactivó a',
  REACTIVACION: 'reactivó a',
  RESTABLECIMIENTO_CONTRASENA: 'restableció la contraseña de',
};

const ROLES: Rol[] = ['ALMACEN', 'FARMACIA', 'SUPERVISION', 'ADMIN'];

interface GrupoPendiente {
  clave: string;
  titulo: string;
  detalle: string;
  tono: 'danger' | 'warning' | 'info';
  usuarios: UsuarioPendiente[];
}

// Inicio de Administración: cuántos usuarios hay por rol, quién necesita atención
// (bloqueados, contraseña temporal, sin entrar), actividad reciente y estado del sistema.
@Component({
  selector: 'app-panel-admin',
  imports: [Topbar, Sidebar, RouterLink, DatePipe],
  templateUrl: './panel-admin.html',
  styleUrl: './panel-admin.css',
})
export class PanelAdmin {
  private readonly api = inject(UsuariosApi);
  protected readonly session = inject(Session);
  protected readonly rolEtiqueta = ROL_ETIQUETA;
  protected readonly accionEtiqueta = ACCION_ETIQUETA;
  protected readonly roles = ROLES;

  readonly items: ItemMenu[] = ADMIN_MENU;

  readonly datos = signal<DatosPanel | null>(null);
  readonly cargando = signal(true);
  readonly error = signal('');
  // Grupo de pendientes abierto (para ver los nombres).
  readonly abierto = signal<string | null>(null);

  readonly fechaHoy = (() => {
    const fecha = new Date().toLocaleDateString('es-MX', { weekday: 'long', day: 'numeric', month: 'long', year: 'numeric' });
    return fecha.charAt(0).toUpperCase() + fecha.slice(1);
  })();

  readonly saludo = (() => {
    const hora = new Date().getHours();
    if (hora < 12) return 'Buenos días';
    if (hora < 19) return 'Buenas tardes';
    return 'Buenas noches';
  })();

  readonly primerNombre = computed(() => (this.session.usuarioActual()?.nombreCompleto ?? '').split(' ')[0]);

  readonly pendientes = computed<GrupoPendiente[]>(() => {
    const d = this.datos();
    if (!d) return [];
    return [
      {
        clave: 'bloqueados',
        titulo: d.bloqueados.length === 1 ? 'usuario bloqueado por intentos fallidos' : 'usuarios bloqueados por intentos fallidos',
        detalle: 'Restablecer su contraseña les quita el bloqueo.',
        tono: 'danger' as const,
        usuarios: d.bloqueados,
      },
      {
        clave: 'temporal',
        titulo: d.contrasenaTemporal.length === 1 ? 'usuario sin cambiar su contraseña temporal' : 'usuarios sin cambiar su contraseña temporal',
        detalle: 'Al entrar por primera vez el sistema les pide cambiarla.',
        tono: 'warning' as const,
        usuarios: d.contrasenaTemporal,
      },
      {
        clave: 'sinEntrar',
        titulo: `${d.sinEntrar.length === 1 ? 'usuario' : 'usuarios'} sin entrar hace más de ${d.diasSinEntrar} días`,
        detalle: 'Revisa si siguen trabajando aquí; si no, desactívalos en Usuarios.',
        tono: 'info' as const,
        usuarios: d.sinEntrar,
      },
    ].filter((grupo) => grupo.usuarios.length > 0);
  });

  constructor() {
    this.cargar();
  }

  cargar(): void {
    this.cargando.set(true);
    this.error.set('');
    this.api.panel().subscribe({
      next: (datos) => {
        this.datos.set(datos);
        this.cargando.set(false);
      },
      error: (err) => {
        this.error.set(err?.error?.mensaje ?? 'No se pudo cargar el resumen.');
        this.cargando.set(false);
      },
    });
  }

  alternar(clave: string): void {
    this.abierto.update((actual) => (actual === clave ? null : clave));
  }

  segundos(ms: number | null): string {
    return ms == null ? '' : `${(ms / 1000).toFixed(1)} s`;
  }
}
