import { DocumentoFirmadoBoton } from '../../../shared/documento-firmado/documento-firmado';
import { DocumentoFirmado, DocumentosFirmadosApi } from '../../../shared/documento-firmado/documentos-firmados-api';
import { Paginacion, Paginador } from '../../../shared/paginador/paginador';
import { Component, computed, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { AlmacenApi, mensajeDeError } from '../../almacen-api';
import { Session } from '../../../auth/session';
import { ActaCaducos, MOTIVO_ACTA, diasSinRecibir, mostrarActa } from '../../../shared/actas-caducos/actas-caducos';
import { InventarioAlmacen } from '../../inventario-almacen';
import { LoteAgrupado, MovimientosEspecialesAlmacen } from '../../movimientos-especiales-almacen';
import { SolicitudesAlmacen, formatoCaducidad } from '../../solicitudes-almacen';

// Movimientos especiales · Caducados (HU19). Los lotes vencidos pasan solos a las 00:00 (usuario "sistema");
// lo que quede pendiente se puede mover a mano.
@Component({
  selector: 'app-caducados',
  imports: [Paginador, DatePipe, FormsModule, DocumentoFirmadoBoton],
  templateUrl: './caducados.html',
  styleUrls: ['../../recepcion-almacen/recepcion-comun.css', '../../despacho/despacho-comun.css', '../movimientos-comun.css', './caducados.css'],
})
export class Caducados {
  // Por páginas: la lista crece con el tiempo.
  readonly pagCaducados = new Paginacion(() => this.movimientos.caducados());

  protected readonly movimientos = inject(MovimientosEspecialesAlmacen);
  private readonly inventario = inject(InventarioAlmacen);
  private readonly solicitudes = inject(SolicitudesAlmacen);
  protected readonly formatoCaducidad = formatoCaducidad;

  // Lote que espera confirmación (id del lote).
  readonly porConfirmar = signal('');

  // Disponible = inventario sin vencidos; así se ve la diferencia con el apartado.
  readonly cajasDisponibles = computed(() => this.inventario.totalCajas() - this.movimientos.vencidosPorApartar().reduce((total, lote) => total + lote.cajas, 0));

  readonly mensaje = signal('');
  readonly tipoMensaje = signal<'success' | 'error'>('success');

  medicamento(clave: string): string {
    return this.solicitudes.nombreMedicamento(clave);
  }

  readonly guardando = signal(false);

  llave(lote: LoteAgrupado): string {
    return String(lote.loteId);
  }

  async confirmar(lote: LoteAgrupado): Promise<void> {
    this.guardando.set(true);
    const error = await this.movimientos.moverACaducados(lote.loteId);
    this.guardando.set(false);
    this.porConfirmar.set('');
    if (error) {
      this.mostrarMensaje(error, 'error');
      return;
    }
    this.mostrarMensaje(`Lote ${lote.lote} movido a caducados: ${lote.cajas} cajas dejan de contar como existencia disponible.`, 'success');
  }

  // ---------- Actas de caducados y dañados que entrega Farmacia ----------
  private readonly api = inject(AlmacenApi);
  private readonly session = inject(Session);
  protected readonly motivoActa = MOTIVO_ACTA;
  protected readonly diasSinRecibir = diasSinRecibir;
  readonly actas = signal<ActaCaducos[]>([]);
  // HU61: acta firmada de cada acta (por id).
  readonly firmados = signal<Record<number, DocumentoFirmado>>({});
  ponerFirmado(d: DocumentoFirmado): void {
    this.firmados.set({ ...this.firmados(), [d.referenciaId]: d });
  }
  readonly porRecibir = computed(() => this.actas().filter((a) => a.estatus === 'ENVIADA'));
  readonly abierta = signal<number | null>(null);
  // Lo recibido por partida (por omisión, lo enviado) y el motivo si llegó distinto.
  readonly recibidas = signal<Record<number, number>>({});
  readonly motivos = signal<Record<number, string>>({});
  readonly recibiendo = signal(false);
  readonly puedeRecibir = computed(() => this.session.usuarioActual()?.rol === 'ALMACEN');

  private readonly documentos = inject(DocumentosFirmadosApi);

  constructor() {
    this.cargarActas();
  }

  private cargarActas(): void {
    this.api.actasCaducos().subscribe({ next: (lista) => this.actas.set(lista), error: () => this.actas.set([]) });
    this.documentos.deTipo('ACTA').subscribe({ next: (m) => this.firmados.set(m), error: () => this.firmados.set({}) });
  }

  abrir(acta: ActaCaducos): void {
    this.abierta.set(this.abierta() === acta.id ? null : acta.id);
    this.recibidas.set(Object.fromEntries(acta.partidas.map((p) => [p.id, p.piezasRecibidas ?? p.piezasEnviadas])));
    this.motivos.set({});
  }

  cambiarRecibidas(id: number, valor: number | string | null): void {
    this.recibidas.update((r) => ({ ...r, [id]: Number(valor ?? 0) }));
  }

  cambiarMotivo(id: number, valor: string): void {
    this.motivos.update((m) => ({ ...m, [id]: valor }));
  }

  faltaParaRecibir(acta: ActaCaducos): string {
    for (const p of acta.partidas) {
      const r = this.recibidas()[p.id];
      if (!Number.isInteger(r) || r < 0 || r > p.piezasEnviadas) return `${p.clave} lote ${p.lote}: lo recibido debe ser de 0 a ${p.piezasEnviadas}.`;
      if (r !== p.piezasEnviadas && !this.motivos()[p.id]?.trim()) return `${p.clave} lote ${p.lote}: llegaron ${r} de ${p.piezasEnviadas}; escribe por qué.`;
    }
    return '';
  }

  recibir(acta: ActaCaducos): void {
    if (this.faltaParaRecibir(acta) || this.recibiendo()) return;
    this.recibiendo.set(true);
    const partidas = acta.partidas.map((p) => ({ partidaId: p.id, piezasRecibidas: this.recibidas()[p.id], motivo: this.motivos()[p.id]?.trim() || null }));
    this.api.recibirActa(acta.id, partidas).subscribe({
      next: (recibida) => {
        this.recibiendo.set(false);
        this.abierta.set(null);
        this.mostrarMensaje(`Acta ${recibida.folio} recibida. Farmacia ya ve que la recibiste.`, 'success');
        this.cargarActas();
      },
      error: (error) => {
        this.recibiendo.set(false);
        this.mostrarMensaje(mensajeDeError(error, 'No se pudo registrar la recepción.'), 'error');
        this.cargarActas();
      },
    });
  }

  imprimirActa(acta: ActaCaducos): void {
    void mostrarActa(acta, this.session.usuarioActual()?.nombreCompleto ?? '', window.open('', '_blank'));
  }

  private mostrarMensaje(texto: string, tipo: 'success' | 'error'): void {
    this.mensaje.set(texto);
    this.tipoMensaje.set(tipo);
  }
}
