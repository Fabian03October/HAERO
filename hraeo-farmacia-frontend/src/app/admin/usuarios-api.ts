import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { Rol, Session } from '../auth/session';
import { API_BASE_URL } from '../api-config';

export interface Usuario {
  id: number;
  nombreCompleto: string;
  nombreUsuario: string;
  correo: string;
  rol: Rol;
  activo: boolean;
  debeCambiarContrasena: boolean;
  turno: Turno | null;
  puesto: Puesto;
}

/** HU56: el rol es el área (qué pantallas ve); el puesto, qué puede hacer. */
export type Puesto = 'JEFE_GENERAL' | 'JEFA_AREA' | 'DESPACHADOR' | 'AUXILIAR_AUDITORIA' | 'AUXILIAR_TRANSPARENCIA' | 'AUXILIAR_CONTABILIDAD';

export const PUESTO_ETIQUETA: Record<Puesto, string> = {
  JEFE_GENERAL: 'Jefe general',
  JEFA_AREA: 'Jefa de área',
  DESPACHADOR: 'Despachador',
  AUXILIAR_AUDITORIA: 'Auxiliar-Auditoría',
  AUXILIAR_TRANSPARENCIA: 'Auxiliar-Transparencia',
  AUXILIAR_CONTABILIDAD: 'Auxiliar-Contabilidad',
};

/** Qué trae cada puesto, en palabras, para que el Administrador sepa qué está dando. */
export const PUESTO_DESCRIPCION: Record<Puesto, string> = {
  JEFE_GENERAL: 'Ve todo; trae el CPM y los reportes de jefatura.',
  JEFA_AREA: 'Trabaja en su área y además ve el CPM y los reportes de jefatura.',
  DESPACHADOR: 'Lo de siempre de su área.',
  AUXILIAR_AUDITORIA: 'En Supervisión solo ve Auditoría; consulta, genera reportes y anota el seguimiento de las alertas.',
  AUXILIAR_TRANSPARENCIA: 'En Supervisión solo ve Transparencia, sin pacientes; lleva la carta canje y el fabricante de los lotes.',
  AUXILIAR_CONTABILIDAD: 'En Supervisión solo verá Contabilidad, cuando existan sus pantallas.',
};

export type Turno = 'MATUTINO' | 'VESPERTINO' | 'DIURNO';

export const TURNO_ETIQUETA: Record<Turno, string> = {
  MATUTINO: 'Matutino',
  VESPERTINO: 'Vespertino',
  DIURNO: 'Diurno',
};

export interface CrearUsuarioRequest {
  nombreCompleto: string;
  nombreUsuario: string;
  correo: string;
  contrasenaTemporal: string;
  rol: Rol;
  turno: Turno;
  puesto: Puesto;
}

export interface EditarUsuarioRequest {
  nombreCompleto: string;
  nombreUsuario: string;
  turno: Turno;
  correo: string;
  rol: Rol;
  puesto: Puesto;
  motivo?: string;
}

/** Permisos sueltos (excepciones) y lo que ya trae cada puesto. */
export interface CatalogoPuestos {
  puestos: Record<Puesto, string>;
  paquetes: Partial<Record<Puesto, string[]>>;
}

export type AccionBitacora = 'ALTA' | 'EDICION' | 'DESACTIVACION' | 'REACTIVACION' | 'RESTABLECIMIENTO_CONTRASENA';

export interface RegistroBitacora {
  id: number;
  fecha: string;
  realizadoPor: string;
  usuarioId: number;
  nombreUsuario: string;
  nombreCompleto: string;
  accion: AccionBitacora;
  detalle: string | null;
}

/** Un usuario de las listas del Inicio de Administración. */
export interface UsuarioPendiente {
  id: number;
  nombreCompleto: string;
  nombreUsuario: string;
  rol: Rol;
  ultimoAcceso: string | null;
  bloqueadoHasta: string | null;
}

/** Inicio de Administración: resumen, pendientes, actividad y estado del sistema. */
export interface PanelAdmin {
  activosPorRol: Partial<Record<Rol, number>>;
  activos: number;
  inactivos: number;
  bloqueados: UsuarioPendiente[];
  contrasenaTemporal: UsuarioPendiente[];
  sinEntrar: UsuarioPendiente[];
  diasSinEntrar: number;
  actividad: RegistroBitacora[];
  ultimosAccesos: UsuarioPendiente[];
  sistema: {
    version: string | null;
    migracion: number | null;
    enMarchaDesde: string;
    intelisisDisponible: boolean;
    intelisisMotivo: string | null;
    intelisisEnCurso: boolean;
    intelisisEstatus: 'OK' | 'ERROR' | null;
    intelisisFin: string | null;
    intelisisDuracionMs: number | null;
    intelisisError: string | null;
  };
}

export interface CambiarContrasenaRequest {
  contrasenaActual: string;
  contrasenaNueva: string;
}

@Injectable({
  providedIn: 'root',
})
export class UsuariosApi {
  private readonly http = inject(HttpClient);
  private readonly session = inject(Session);

  private cabeceras() {
    return { headers: { Authorization: `Bearer ${this.session.obtenerToken()}` } };
  }

  listar(nombre?: string): Observable<Usuario[]> {
    const params = nombre ? { nombre } : undefined;
    return this.http.get<Usuario[]>(`${API_BASE_URL}/usuarios`, { ...this.cabeceras(), params });
  }

  obtener(id: number): Observable<Usuario> {
    return this.http.get<Usuario>(`${API_BASE_URL}/usuarios/${id}`, this.cabeceras());
  }

  crear(request: CrearUsuarioRequest): Observable<Usuario> {
    return this.http.post<Usuario>(`${API_BASE_URL}/usuarios`, request, this.cabeceras());
  }

  editar(id: number, request: EditarUsuarioRequest): Observable<Usuario> {
    return this.http.put<Usuario>(`${API_BASE_URL}/usuarios/${id}`, request, this.cabeceras());
  }

  desactivar(id: number): Observable<Usuario> {
    return this.http.patch<Usuario>(`${API_BASE_URL}/usuarios/${id}/desactivar`, {}, this.cabeceras());
  }

  reactivar(id: number): Observable<Usuario> {
    return this.http.patch<Usuario>(`${API_BASE_URL}/usuarios/${id}/reactivar`, {}, this.cabeceras());
  }

  restablecerContrasena(id: number, contrasenaTemporal: string): Observable<Usuario> {
    return this.http.patch<Usuario>(
      `${API_BASE_URL}/usuarios/${id}/restablecer-contrasena`,
      { contrasenaTemporal },
      this.cabeceras(),
    );
  }

  /** HU41: quién hizo qué con cada cuenta; fechas en formato AAAA-MM-DD. */
  bitacora(filtro: { usuarioId?: number; desde?: string; hasta?: string }): Observable<RegistroBitacora[]> {
    const params: Record<string, string> = {};
    if (filtro.usuarioId) params['usuarioId'] = String(filtro.usuarioId);
    if (filtro.desde) params['desde'] = filtro.desde;
    if (filtro.hasta) params['hasta'] = filtro.hasta;
    return this.http.get<RegistroBitacora[]>(`${API_BASE_URL}/usuarios/bitacora`, { ...this.cabeceras(), params });
  }

  catalogoPermisos(): Observable<Record<string, string>> {
    return this.http.get<Record<string, string>>(`${API_BASE_URL}/usuarios/permisos`, this.cabeceras());
  }

  catalogoPuestos(): Observable<CatalogoPuestos> {
    return this.http.get<CatalogoPuestos>(`${API_BASE_URL}/usuarios/puestos`, this.cabeceras());
  }

  permisosDe(id: number): Observable<string[]> {
    return this.http.get<string[]>(`${API_BASE_URL}/usuarios/${id}/permisos`, this.cabeceras());
  }

  asignarPermisos(id: number, permisos: string[], motivo?: string): Observable<string[]> {
    const params: Record<string, string> = motivo ? { motivo } : {};
    return this.http.put<string[]>(`${API_BASE_URL}/usuarios/${id}/permisos`, permisos, { ...this.cabeceras(), params });
  }

  panel(): Observable<PanelAdmin> {
    return this.http.get<PanelAdmin>(`${API_BASE_URL}/usuarios/panel`, this.cabeceras());
  }

  cambiarMiContrasena(request: CambiarContrasenaRequest): Observable<void> {
    return this.http.put<void>(`${API_BASE_URL}/usuarios/me/contrasena`, request, this.cabeceras());
  }
}
