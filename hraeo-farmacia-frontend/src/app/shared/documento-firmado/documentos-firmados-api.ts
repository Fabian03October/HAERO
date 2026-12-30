import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { API_BASE_URL } from '../../api-config';
import { Session } from '../../auth/session';

export type TipoDocumento = 'ACTA' | 'DESPACHO';
export interface DocumentoFirmado { id: number; tipo: TipoDocumento; referenciaId: number; nombre: string; contentType: string; tamano: number; subidoPor: string; subidoEn: string }
/** BAJA = caducado o dañado sin mandar a Almacén; ACTA_ENVIADA = Almacén no la ha recibido; ACTA y DESPACHO = sin documento firmado. */
export interface PendienteDocumento { tipo: TipoDocumento | 'BAJA' | 'ACTA_ENVIADA'; referenciaId: number; folio: string | null; fecha: string; claves: string }

/** HU61: actas y vales firmados. Almacén usa /almacen y Farmacia y Supervisión /farmacia. */
@Injectable({ providedIn: 'root' })
export class DocumentosFirmadosApi {
  private readonly http = inject(HttpClient);
  private readonly session = inject(Session);
  private base(): string {
    return `${API_BASE_URL}/${this.session.usuarioActual()?.rol === 'ALMACEN' ? 'almacen' : 'farmacia'}/documentos-firmados`;
  }
  private cabeceras() {
    return { headers: { Authorization: `Bearer ${this.session.obtenerToken()}` } };
  }

  deTipo(tipo: TipoDocumento): Observable<Record<number, DocumentoFirmado>> {
    return this.http.get<Record<number, DocumentoFirmado>>(this.base(), { ...this.cabeceras(), params: { tipo } });
  }
  todos(): Observable<DocumentoFirmado[]> { return this.http.get<DocumentoFirmado[]>(`${this.base()}/todos`, this.cabeceras()); }
  pendientes(): Observable<PendienteDocumento[]> { return this.http.get<PendienteDocumento[]>(`${this.base()}/pendientes`, this.cabeceras()); }
  subir(tipo: TipoDocumento, referenciaId: number, archivo: File): Observable<DocumentoFirmado> {
    const datos = new FormData();
    datos.append('documento', archivo);
    return this.http.post<DocumentoFirmado>(`${this.base()}/${tipo}/${referenciaId}`, datos, this.cabeceras());
  }
  /** Lo abre en otra pestaña (la descarga lleva la sesión, por eso no es un enlace directo). */
  abrir(doc: DocumentoFirmado): void {
    const pestana = window.open('', '_blank');
    this.http.get(`${this.base()}/archivo/${doc.id}`, { ...this.cabeceras(), responseType: 'blob' }).subscribe({
      next: (blob) => {
        const url = URL.createObjectURL(blob);
        if (pestana) pestana.location.href = url;
        else window.open(url, '_blank');
      },
      error: () => pestana?.close(),
    });
  }
}
