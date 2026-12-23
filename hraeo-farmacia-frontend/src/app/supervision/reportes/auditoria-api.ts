import { HttpClient } from '@angular/common/http';
import { Injectable, WritableSignal, effect, inject, signal } from '@angular/core';
import { Observable } from 'rxjs';
import { API_BASE_URL } from '../../api-config';
import { Session } from '../../auth/session';

/** Áreas a donde Farmacia entrega (por el folio de la receta). */
export const AREAS_ENTREGA: Record<string, string> = {
  HOSPITALIZACION: 'Hospitalización',
  QUIMIOTERAPIA: 'Quimioterapia',
  CONSULTA: 'Consulta general',
  QUIROFANO: 'Quirófano',
};
export const SIN_FUENTE = 'Sin fuente identificada';

export interface ConsumoFuente { clave: string; descripcion: string; area: string; fuente: string; piezas: number; lotes: number }

/** Reportes de Supervisión (/api/supervision). Lo único que se escribe es la carta canje (HU70, HU71). */
@Injectable({ providedIn: 'root' })
export class AuditoriaApi {
  private readonly http = inject(HttpClient);
  private readonly session = inject(Session);

  get<T>(ruta: string, params: Record<string, string | null | undefined> = {}): Observable<T> {
    const limpios = Object.fromEntries(Object.entries(params).filter(([, v]) => v !== null && v !== undefined && v !== '')) as Record<string, string>;
    return this.http.get<T>(`${API_BASE_URL}/supervision/${ruta}`, {
      headers: { Authorization: `Bearer ${this.session.obtenerToken()}` },
      params: limpios,
    });
  }

  /** POST o PUT con JSON, o con un archivo (campo "documento"). */
  enviar<T>(metodo: 'POST' | 'PUT', ruta: string, cuerpo: object | File): Observable<T> {
    let datos: object | FormData = cuerpo;
    if (cuerpo instanceof File) {
      datos = new FormData();
      (datos as FormData).append('documento', cuerpo);
    }
    return this.http.request<T>(metodo, `${API_BASE_URL}/supervision/${ruta}`, {
      headers: { Authorization: `Bearer ${this.session.obtenerToken()}` },
      body: datos,
    });
  }
}

/** Primer y último día del mes en curso (AAAA-MM-DD). */
export function mesActual(): { desde: string; hasta: string } {
  const hoy = new Date();
  const desde = new Date(hoy.getFullYear(), hoy.getMonth(), 1).toLocaleDateString('en-CA');
  return { desde, hasta: hoy.toLocaleDateString('en-CA') };
}

export function periodoTexto(desde: string, hasta: string): string {
  const f = (d: string) => d.split('-').reverse().join('/');
  return `Del ${f(desde)} al ${f(hasta)}`;
}

/**
 * HU72: un filtro del reporte que se recuerda para la próxima vez (en esta computadora y para este usuario).
 * Las fechas y las claves no se guardan: cada consulta las cambia.
 */
export function filtroGuardado<T>(reporte: string, filtro: string, inicial: T): WritableSignal<T> {
  const clave = `reporte.${inject(Session).usuarioActual()?.nombreUsuario ?? ''}.${reporte}.${filtro}`;
  let valor = inicial;
  try {
    const leido = localStorage.getItem(clave);
    if (leido !== null) valor = JSON.parse(leido) as T;
  } catch { /* si no se puede leer, el valor de siempre */ }
  const s = signal<T>(valor);
  effect(() => localStorage.setItem(clave, JSON.stringify(s())));
  return s;
}
