import { Component, inject, input, output, signal } from '@angular/core';
import { mensajeDeError } from '../../almacen/almacen-api';
import { DocumentoFirmado, DocumentosFirmadosApi, TipoDocumento } from './documentos-firmados-api';

// HU61: "Ver firmado" si ya está; si no, "Subir firmado" (PDF o foto) para quien le toca subirlo.
@Component({
  selector: 'app-documento-firmado',
  template: `
    @if (doc(); as d) {
      <button type="button" class="link-button doc-firmado ok" [title]="'Subió ' + d.subidoPor + ' el ' + fecha(d.subidoEn)" (click)="api.abrir(d)">📎 Ver firmado</button>
    } @else if (puedeSubir()) {
      <label class="link-button doc-firmado falta" [class.subiendo]="subiendo()">
        {{ subiendo() ? 'Subiendo…' : '⬆ Subir firmado' }}
        <input type="file" accept="application/pdf,image/jpeg,image/png" hidden [disabled]="subiendo()" (change)="subir($event)" />
      </label>
    } @else {
      <small class="doc-firmado falta">Sin documento firmado</small>
    }
    @if (error()) { <small class="doc-error">{{ error() }}</small> }
  `,
  styles: `
    .doc-firmado { font-size: 12px; white-space: nowrap; cursor: pointer; }
    .doc-firmado.falta { color: var(--color-warn-text); }
    .doc-firmado.ok { color: var(--color-success-text); }
    .doc-error { display: block; color: var(--color-danger-text); font-size: 11px; }
  `,
})
export class DocumentoFirmadoBoton {
  protected readonly api = inject(DocumentosFirmadosApi);
  readonly tipo = input.required<TipoDocumento>();
  readonly referencia = input.required<number>();
  readonly doc = input<DocumentoFirmado | null | undefined>(null);
  readonly puedeSubir = input(false);
  readonly subido = output<DocumentoFirmado>();
  readonly subiendo = signal(false);
  readonly error = signal('');

  subir(evento: Event): void {
    const campo = evento.target as HTMLInputElement;
    const archivo = campo.files?.[0];
    campo.value = '';
    if (!archivo) return;
    if (archivo.size > 10 * 1024 * 1024) {
      this.error.set('Máximo 10 MB.');
      return;
    }
    this.error.set('');
    this.subiendo.set(true);
    this.api.subir(this.tipo(), this.referencia(), archivo).subscribe({
      next: (d) => { this.subiendo.set(false); this.subido.emit(d); },
      error: (e) => { this.subiendo.set(false); this.error.set(mensajeDeError(e, 'No se pudo subir.')); },
    });
  }

  fecha(valor: string): string {
    return new Date(valor).toLocaleString('es-MX');
  }
}
