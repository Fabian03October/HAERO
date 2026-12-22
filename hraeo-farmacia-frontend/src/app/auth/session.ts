import { HttpClient } from '@angular/common/http';
import { Injectable, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { API_BASE_URL } from '../api-config';

export type Rol = 'ALMACEN' | 'FARMACIA' | 'SUPERVISION' | 'ADMIN';

export interface UsuarioSesion {
  nombreCompleto: string;
  nombreUsuario: string;
  rol: Rol;
  debeCambiarContrasena: boolean;
  // Políticas de uso y privacidad aceptadas, según el servidor (null si nunca).
  versionPoliticasAceptada?: string | null;
  fechaAceptacionPoliticas?: string | null;
  // HU56: qué puede hacer en su área (p. ej. JEFA_AREA, AUXILIAR_AUDITORIA).
  puesto?: string;
}

export const RUTA_POR_ROL: Record<Rol, string> = {
  ALMACEN: '/almacen',
  FARMACIA: '/farmacia',
  SUPERVISION: '/supervision',
  ADMIN: '/admin',
};

export const ROL_ETIQUETA: Record<Rol, string> = {
  ALMACEN: 'Almacén',
  FARMACIA: 'Farmacia',
  SUPERVISION: 'Supervisión',
  ADMIN: 'Administrador',
};


const SESSION_STORAGE_KEY = 'hraeo.session';
export const TOKEN_STORAGE_KEY = 'hraeo.token';
// Última petición al servidor (de cualquier pestaña): el servidor cierra la sesión tras 15 min sin peticiones.
const ACTIVIDAD_STORAGE_KEY = 'hraeo.actividad';
export const LIMITE_INACTIVIDAD_MS = 25 * 60 * 1000;

// Contacto para restablecer contraseñas (temporal, mientras se define el correo oficial de soporte).
export const CONTACTO_ADMINISTRADOR = 'egarcia.hraeo@imssbienestar.gob.mx';

interface LoginResponse {
  token: string;
  rol: Rol;
  debeCambiarContrasena: boolean;
  nombreCompleto: string;
  versionPoliticasAceptada: string | null;
  fechaAceptacionPoliticas: string | null;
  puesto: string;
}

const ERROR_INICIO_POR_DEFECTO = 'Usuario o contraseña incorrecta.';

@Injectable({
  providedIn: 'root',
})
export class Session {
  private readonly http = inject(HttpClient);

  readonly usuarioActual = signal<UsuarioSesion | null>(null);
  // Por qué se cerró la sesión sin que el usuario lo pidiera; el login lo muestra.
  readonly motivoSalida = signal('');
  // Por qué falló el último inicio de sesión (credenciales o cuenta bloqueada).
  readonly errorInicio = signal('');

  private token: string | null = null;

  constructor() {
    this.restaurarSesion();
  }

  obtenerToken(): string | null {
    return this.token;
  }

  /** Se llama en cada petición al servidor; se comparte entre pestañas por localStorage. */
  marcarActividad(): void {
    try {
      localStorage.setItem(ACTIVIDAD_STORAGE_KEY, String(Date.now()));
    } catch {
      // Sin almacenamiento solo se pierde el aviso previo; el servidor sigue cerrando la sesión.
    }
  }

  /** Milisegundos desde la última petición al servidor de cualquier pestaña. */
  inactivoDesde(): number {
    let ultima = 0;
    try {
      ultima = Number(localStorage.getItem(ACTIVIDAD_STORAGE_KEY)) || 0;
    } catch {
      return 0;
    }
    return ultima ? Date.now() - ultima : 0;
  }

  /** Otra pestaña cerró la sesión (o entró con otra cuenta): se aplica aquí sin llamar al servidor. */
  sincronizarConOtraPestana(): void {
    const token = localStorage.getItem(TOKEN_STORAGE_KEY);
    if (!token) {
      if (this.usuarioActual()) this.expirar('Se cerró la sesión en otra pestaña de este navegador.');
    } else if (token !== this.token) {
      this.restaurarSesion();
    }
  }

  async iniciarSesion(nombreUsuario: string, contrasena: string): Promise<UsuarioSesion | null> {
    try {
      const respuesta = await firstValueFrom(
        this.http.post<LoginResponse>(`${API_BASE_URL}/auth/login`, { nombreUsuario, contrasena }),
      );

      this.token = respuesta.token;
      this.motivoSalida.set('');
      this.errorInicio.set('');
      const usuario: UsuarioSesion = {
        nombreCompleto: respuesta.nombreCompleto,
        nombreUsuario,
        rol: respuesta.rol,
        debeCambiarContrasena: respuesta.debeCambiarContrasena,
        versionPoliticasAceptada: respuesta.versionPoliticasAceptada,
        fechaAceptacionPoliticas: respuesta.fechaAceptacionPoliticas,
        puesto: respuesta.puesto,
      };
      this.usuarioActual.set(usuario);
      this.persistirSesion(usuario);
      this.marcarActividad();
      return usuario;
    } catch (error) {
      // El backend explica el motivo (p. ej. cuenta bloqueada por intentos fallidos).
      const mensaje = (error as { error?: { mensaje?: string } })?.error?.mensaje;
      this.errorInicio.set(mensaje ? (mensaje.endsWith('.') ? mensaje : `${mensaje}.`) : ERROR_INICIO_POR_DEFECTO);
      return null;
    }
  }

  /** Registra en el servidor que el usuario aceptó esta versión de las políticas. */
  async aceptarPoliticas(version: string): Promise<void> {
    const usuario = this.usuarioActual();
    if (!usuario || !this.token) throw new Error('No hay sesión activa');
    const respuesta = await firstValueFrom(
      this.http.put<{ version: string; fecha: string }>(
        `${API_BASE_URL}/usuarios/me/politicas`,
        { version },
        { headers: { Authorization: `Bearer ${this.token}` } },
      ),
    );
    const actualizado: UsuarioSesion = { ...usuario, versionPoliticasAceptada: respuesta.version, fechaAceptacionPoliticas: respuesta.fecha };
    this.usuarioActual.set(actualizado);
    this.persistirSesion(actualizado);
  }

  cerrarSesion(): void {
    const token = this.token;
    this.token = null;
    this.usuarioActual.set(null);
    localStorage.removeItem(SESSION_STORAGE_KEY);
    localStorage.removeItem(TOKEN_STORAGE_KEY);

    if (token) {
      this.http
        .post(`${API_BASE_URL}/auth/logout`, {}, { headers: { Authorization: `Bearer ${token}` } })
        .subscribe({ error: () => {} });
    }
  }

  /**
   * La sesión dejó de ser válida en el servidor: se borra localmente (sin llamar
   * a /logout, que también fallaría) y se guarda el motivo para el login.
   */
  expirar(motivo: string): void {
    if (!this.usuarioActual()) return;
    this.token = null;
    this.usuarioActual.set(null);
    localStorage.removeItem(SESSION_STORAGE_KEY);
    localStorage.removeItem(TOKEN_STORAGE_KEY);
    this.motivoSalida.set(motivo);
  }

  /** El servidor dice que falta algo antes de usar el sistema; el guard lo manda ahí. */
  marcarPendiente(que: 'contrasena' | 'politicas'): void {
    const usuario = this.usuarioActual();
    if (!usuario) return;
    const actualizado: UsuarioSesion =
      que === 'contrasena'
        ? { ...usuario, debeCambiarContrasena: true }
        : { ...usuario, versionPoliticasAceptada: null, fechaAceptacionPoliticas: null };
    this.usuarioActual.set(actualizado);
    this.persistirSesion(actualizado);
  }

  restaurarSesion(): void {
    const usuarioGuardado = localStorage.getItem(SESSION_STORAGE_KEY);
    const tokenGuardado = localStorage.getItem(TOKEN_STORAGE_KEY);

    if (!usuarioGuardado || !tokenGuardado) {
      return;
    }

    try {
      const usuario = JSON.parse(usuarioGuardado) as UsuarioSesion;
      if (usuario.nombreUsuario && usuario.nombreCompleto && usuario.rol) {
        this.token = tokenGuardado;
        this.usuarioActual.set(usuario);
      }
    } catch {
      localStorage.removeItem(SESSION_STORAGE_KEY);
      localStorage.removeItem(TOKEN_STORAGE_KEY);
    }
  }

  private persistirSesion(usuario: UsuarioSesion): void {
    localStorage.setItem(SESSION_STORAGE_KEY, JSON.stringify(usuario));
    if (this.token) {
      localStorage.setItem(TOKEN_STORAGE_KEY, this.token);
    }
  }
}
