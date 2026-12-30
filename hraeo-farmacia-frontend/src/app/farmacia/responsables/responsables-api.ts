import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { API_BASE_URL } from '../../api-config';
import { Session } from '../../auth/session';

export interface Asignacion { clave: string; medicamento: string; usuarioId: number; quimico: string; asignadoPor: string; asignadoEn: string }
export interface ClaveSinResponsable { clave: string; medicamento: string; piezas: number }
export interface Quimico { id: number; nombre: string }
export interface LoteAContar {
  loteId: number; clave: string; medicamento: string; lote: string; caducidad: string; estante: string | null; folioEstante: string | null;
  conteo1: number | null; conteo2: number | null; conteo3: number | null;
}
export interface ConteoRegistrado {
  dia: string; quimico: string; clave: string; lote: string; estante: string | null; numero: number; cantidad: number; sistema: number; registradoEn: string;
}
export interface RespuestaConteo { respuesta: 'DESPUES' | 'HOY_NO' | null; motivo: string | null }
export interface LotePorCaducar { clave: string; medicamento: string; lote: string; caducidad: string; piezas: number; restante: string }

/** HU59: químicos responsables por clave. */
@Injectable({ providedIn: 'root' })
export class ResponsablesApi {
  private readonly http = inject(HttpClient);
  private readonly session = inject(Session);
  private readonly base = `${API_BASE_URL}/farmacia/responsables`;
  private cabeceras() {
    return { headers: { Authorization: `Bearer ${this.session.obtenerToken()}` } };
  }

  asignaciones(): Observable<Asignacion[]> { return this.http.get<Asignacion[]>(this.base, this.cabeceras()); }
  sinResponsable(): Observable<ClaveSinResponsable[]> { return this.http.get<ClaveSinResponsable[]>(`${this.base}/sin-responsable`, this.cabeceras()); }
  quimicos(): Observable<Quimico[]> { return this.http.get<Quimico[]>(`${this.base}/quimicos`, this.cabeceras()); }
  misPorCaducar(): Observable<LotePorCaducar[]> { return this.http.get<LotePorCaducar[]>(`${this.base}/mis-por-caducar`, this.cabeceras()); }
  miConteo(): Observable<LoteAContar[]> { return this.http.get<LoteAContar[]>(`${this.base}/mi-conteo`, this.cabeceras()); }
  contar(loteId: number, numero: number, cantidad: number): Observable<LoteAContar> {
    return this.http.put<LoteAContar>(`${this.base}/mi-conteo`, { loteId, numero, cantidad }, this.cabeceras());
  }
  /** Lo que contestó hoy a "¿Quieres contar tus claves?" (null = nada todavía). */
  respuestaDeHoy(): Observable<RespuestaConteo> { return this.http.get<RespuestaConteo>(`${this.base}/mi-conteo/respuesta`, this.cabeceras()); }
  responderConteo(respuesta: 'DESPUES' | 'HOY_NO', motivo?: string): Observable<RespuestaConteo> {
    return this.http.post<RespuestaConteo>(`${this.base}/mi-conteo/respuesta`, { respuesta, motivo }, this.cabeceras());
  }
  conteos(): Observable<ConteoRegistrado[]> { return this.http.get<ConteoRegistrado[]>(`${this.base}/conteos`, this.cabeceras()); }
  asignar(usuarioId: number | null, claves: string[], motivo?: string): Observable<number> {
    return this.http.put<number>(this.base, { usuarioId, claves, motivo }, this.cabeceras());
  }
}
