import { HttpClient } from '@angular/common/http';
import { Component, inject, output, signal } from '@angular/core';
import { API_BASE_URL } from '../../../api-config';
import { Session } from '../../../auth/session';
import { ExpedienteCanje, fechaCorta } from '../../../supervision/reportes/carta-canje';
import { mensajeDeError } from '../../almacen-api';

// HU70 CA3–CA4: el aviso de los canjes por carta canje que llegan hoy (Transparencia activó la recepción).
// Almacén registra el canje como siempre y aquí sube la factura en 0; con eso el expediente se cierra solo.
@Component({
  selector: 'app-canjes-por-carta',
  template: `
    @if (porRecibir().length) {
      <section class="card aviso-canje">
        <div class="card-heading">
          <div>
            <p class="eyebrow">Aviso de Transparencia</p>
            <h2>Canjes por carta canje que llegan hoy</h2>
          </div>
          <div class="counters"><span>{{ porRecibir().length }}</span></div>
        </div>
        <p class="card-help">El proveedor quedó de entregar estos lotes nuevos. Registra el canje y después sube la factura en 0 para cerrar el expediente.</p>
        @if (error()) { <div class="message error">{{ error() }}</div> }
        <ul class="lista-canje">
          @for (x of porRecibir(); track x.id) {
            <li>
              <span><strong>{{ x.clave }}</strong> · {{ x.descripcion }}</span>
              <span>Lote {{ x.lote }} · pactado para el {{ fecha(x.fechaPactada) }} · {{ x.proveedorNombre ?? x.proveedor ?? '' }}</span>
              @if (x.canje; as c) {
                <span>Canje registrado: lote {{ c.loteNuevo }}</span>
                <label class="link-add">{{ subiendo() === x.id ? 'Subiendo…' : '⬆ Subir factura en 0' }}
                  <input type="file" accept="application/pdf,image/jpeg,image/png" hidden [disabled]="subiendo() !== null" (change)="subir(x, $event)" />
                </label>
              } @else {
                <button type="button" class="link-add" (click)="canjear.emit({ clave: x.clave, lote: x.lote })">Canjear</button>
              }
            </li>
          }
        </ul>
      </section>
    }
    @if (cerrado()) { <div class="message success" role="status">{{ cerrado() }}</div> }
  `,
  styleUrls: ['../../recepcion-almacen/recepcion-comun.css', '../../despacho/despacho-comun.css', '../movimientos-comun.css'],
})
export class CanjesPorCarta {
  private readonly http = inject(HttpClient);
  private readonly session = inject(Session);
  readonly canjear = output<{ clave: string; lote: string }>();
  readonly porRecibir = signal<ExpedienteCanje[]>([]);
  readonly subiendo = signal<number | null>(null);
  readonly error = signal('');
  readonly cerrado = signal('');
  readonly fecha = fechaCorta;

  private readonly base = `${API_BASE_URL}/almacen/carta-canje`;
  private cabeceras() {
    return { headers: { Authorization: `Bearer ${this.session.obtenerToken()}` } };
  }

  constructor() {
    this.cargar();
  }

  cargar(): void {
    this.http.get<ExpedienteCanje[]>(`${this.base}/por-recibir`, this.cabeceras()).subscribe({ next: (l) => this.porRecibir.set(l), error: () => {} });
  }

  subir(x: ExpedienteCanje, evento: Event): void {
    const campo = evento.target as HTMLInputElement;
    const archivo = campo.files?.[0];
    campo.value = '';
    if (!archivo) return;
    if (archivo.size > 10 * 1024 * 1024) { this.error.set('El archivo no puede pesar más de 10 MB.'); return; }
    const datos = new FormData();
    datos.append('documento', archivo);
    this.error.set('');
    this.subiendo.set(x.id);
    this.http.post<ExpedienteCanje>(`${this.base}/${x.id}/factura`, datos, this.cabeceras()).subscribe({
      next: () => {
        this.subiendo.set(null);
        this.cerrado.set(`Se subió la factura en 0 del lote ${x.lote}. El expediente quedó cerrado.`);
        this.cargar();
      },
      error: (e) => { this.subiendo.set(null); this.error.set(mensajeDeError(e, 'No se pudo subir la factura.')); },
    });
  }
}
