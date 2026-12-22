import { Component, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { DocumentoFirmado, DocumentosFirmadosApi } from '../../shared/documento-firmado/documentos-firmados-api';

// HU61: Supervisión y Auditoría ven y descargan todas las actas y vales firmados.
@Component({
  selector: 'app-documentos-firmados',
  imports: [DatePipe],
  template: `
    <section class="card">
      <h2>Documentos firmados</h2>
      <p class="card-help">Actas de caducados firmadas (las sube Almacén al recibirlas) y vales de despacho firmados (los sube Farmacia al recibir).</p>
      <div class="table-wrap">
        <table>
          <thead><tr><th>Tipo</th><th>Referencia</th><th>Archivo</th><th>Subió</th><th>Fecha</th><th></th></tr></thead>
          <tbody>
            @for (d of docs(); track d.id) {
              <tr>
                <td>{{ d.tipo === 'ACTA' ? 'Acta de caducados' : 'Vale de despacho' }}</td>
                <td><strong>{{ d.tipo === 'ACTA' ? 'CAD-' + pad(d.referenciaId) : 'Recepción ' + d.referenciaId }}</strong></td>
                <td>{{ d.nombre }} <small>({{ (d.tamano / 1024).toFixed(0) }} KB)</small></td>
                <td>{{ d.subidoPor }}</td>
                <td>{{ d.subidoEn | date: 'dd/MM/yyyy HH:mm' }}</td>
                <td><button type="button" class="link-button" (click)="api.abrir(d)">📎 Abrir</button></td>
              </tr>
            } @empty {
              <tr><td colspan="6" class="empty">Todavía no se ha subido ningún documento firmado.</td></tr>
            }
          </tbody>
        </table>
      </div>
    </section>
  `,
})
export class DocumentosFirmados {
  protected readonly api = inject(DocumentosFirmadosApi);
  readonly docs = signal<DocumentoFirmado[]>([]);

  constructor() {
    this.api.todos().subscribe({ next: (l) => this.docs.set(l), error: () => this.docs.set([]) });
  }

  pad(id: number): string {
    return String(id).padStart(4, '0');
  }
}
