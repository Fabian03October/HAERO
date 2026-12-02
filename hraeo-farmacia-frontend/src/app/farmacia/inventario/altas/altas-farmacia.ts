import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ROL_ETIQUETA, Session } from '../../../auth/session';
import { Topbar } from '../../../shared/topbar/topbar';
import { Sidebar } from '../../../shared/sidebar/sidebar';
import { mensajeDeError, Medicamento } from '../../../almacen/almacen-api';
import { FARMACIA_MENU } from '../../farmacia-nav';
import { AltaResumen, EntregaEncontrada, FarmaciaApi, LoteFarmacia, SurtidoHistorial } from '../../farmacia-api';
import { BuscadorMedicamento } from '../../buscador-medicamento/buscador-medicamento';
import { juntarPorReceta } from '../../dispensacion/devoluciones/devoluciones';
import { abrirEn, pestanaParaImprimir } from '../../hojas-baja/abrir-hoja-baja';

// Renglón de la lista de alta: de lo entregado a un paciente (partidaEntregaId) o solo clave y lote (sin paciente).
interface RenglonAlta {
  llave: string;
  clave: string;
  medicamento: string;
  lote: string;
  piezas: number;
  maximo: number | null;
  partidaEntregaId: number | null;
  paciente: string | null;
}

// Farmacia · Devolución de stock (alta): buscar lo surtido (expediente, paciente, receta y fechas) o agregar por clave,
// elegir lo que regresó → verificar → finalizar; vuelve al inventario y sale la hoja de alta.
@Component({
  selector: 'app-altas-farmacia',
  imports: [FormsModule, Topbar, Sidebar, BuscadorMedicamento],
  templateUrl: './altas-farmacia.html',
  styleUrls: ['../../panel-farmacia/panel-farmacia.css', '../../farmacia-comun.css'],
})
export class AltasFarmacia {
  protected readonly session = inject(Session);
  protected readonly rolEtiqueta = ROL_ETIQUETA;
  readonly items = FARMACIA_MENU;
  private readonly api = inject(FarmaciaApi);

  private readonly hoy = new Date().toLocaleDateString('en-CA');
  desde = this.hoy;
  hasta = this.hoy;
  buscar = '';
  readonly surtidos = signal<SurtidoHistorial[]>([]);
  readonly abierta = signal<EntregaEncontrada | null>(null);
  readonly piezasDe = signal<Record<number, number | null>>({});

  // Sin paciente: clave + lote + piezas.
  readonly medicamento = signal<Medicamento | null>(null);
  readonly lotesDeClave = signal<LoteFarmacia[]>([]);
  loteSinPaciente = '';
  piezasSinPaciente: number | null = null;

  readonly lista = signal<RenglonAlta[]>([]);
  readonly motivo = signal('');
  readonly paso = signal<'CAPTURA' | 'VERIFICAR'>('CAPTURA');
  readonly guardando = signal(false);
  readonly mensaje = signal<{ tipo: 'ok' | 'error'; texto: string } | null>(null);
  readonly altasHoy = signal<AltaResumen[]>([]);

  readonly paciente = computed(() => this.lista().find((r) => r.paciente)?.paciente ?? null);
  readonly totalPiezas = computed(() => this.lista().reduce((t, r) => t + r.piezas, 0));
  readonly falta = computed(() => {
    if (!this.lista().length) return 'Agrega lo que regresó.';
    if (!this.motivo().trim()) return 'Escribe por qué regresa (ej. alta del paciente, cambio de tratamiento, sobró del stock).';
    return '';
  });

  constructor() {
    this.cargarSurtidos();
    this.cargarAltas();
  }

  cargarSurtidos(): void {
    if (this.hasta < this.desde) this.hasta = this.desde;
    this.api.historialSurtidos(this.desde, this.hasta, '', this.buscar).subscribe({
      next: (lista) => this.surtidos.set(lista),
      error: (e) => this.mensaje.set({ tipo: 'error', texto: mensajeDeError(e, 'No se pudo buscar lo surtido.') }),
    });
  }

  private cargarAltas(): void {
    this.api.altasDelDia(this.hoy).subscribe({ next: (lista) => this.altasHoy.set(lista) });
  }

  // Abre lo surtido a ese paciente (todas las entregas de la receta en el día) para elegir qué regresó.
  abrir(s: SurtidoHistorial): void {
    this.api.buscarEntregas(s.receta).subscribe({
      next: (lista) => {
        const dia = s.fecha.slice(0, 10);
        const juntas = juntarPorReceta(lista.filter((e) => e.fecha.slice(0, 10) === dia));
        this.abierta.set(juntas[0] ?? null);
        this.piezasDe.set({});
      },
      error: (e) => this.mensaje.set({ tipo: 'error', texto: mensajeDeError(e, 'No se pudo abrir lo surtido.') }),
    });
  }

  ponerPiezas(partidaId: number, piezas: number | null): void {
    this.piezasDe.update((actual) => ({ ...actual, [partidaId]: piezas }));
  }

  disponible(p: EntregaEncontrada['partidas'][number]): number {
    const enLista = this.lista().find((r) => r.partidaEntregaId === p.partidaId)?.piezas ?? 0;
    return p.entregada - p.devuelta - enLista;
  }

  agregarDeEntrega(): void {
    const e = this.abierta();
    if (!e) return;
    const nuevos: RenglonAlta[] = [];
    for (const p of e.partidas) {
      const piezas = Number(this.piezasDe()[p.partidaId] ?? 0);
      if (!piezas) continue;
      if (!Number.isInteger(piezas) || piezas < 0 || piezas > this.disponible(p)) {
        return this.mensaje.set({ tipo: 'error', texto: `${p.clave} lote ${p.lote}: se pueden regresar hasta ${this.disponible(p)} piezas.` });
      }
      nuevos.push({ llave: `p${p.partidaId}`, clave: p.clave, medicamento: p.medicamento, lote: p.lote, piezas, maximo: p.entregada - p.devuelta,
        partidaEntregaId: p.partidaId, paciente: `${e.paciente}${e.expediente ? ' · Exp. ' + e.expediente : ''}` });
    }
    if (!nuevos.length) return this.mensaje.set({ tipo: 'error', texto: 'Escribe las piezas que regresaron.' });
    this.juntar(nuevos);
    this.abierta.set(null);
  }

  elegirMedicamento(m: Medicamento): void {
    this.medicamento.set(m);
    this.loteSinPaciente = '';
    this.api.existencias().subscribe({ next: (lotes) => this.lotesDeClave.set(lotes.filter((l) => l.clave === m.clave)) });
  }

  agregarSinPaciente(): void {
    const m = this.medicamento();
    const piezas = Number(this.piezasSinPaciente);
    if (!m || !this.loteSinPaciente.trim() || !Number.isInteger(piezas) || piezas <= 0) {
      return this.mensaje.set({ tipo: 'error', texto: 'Elige el medicamento, escribe el lote de la caja y las piezas.' });
    }
    this.juntar([{ llave: `l${m.clave}|${this.loteSinPaciente.trim().toUpperCase()}`, clave: m.clave, medicamento: m.nombreGenerico,
      lote: this.loteSinPaciente.trim(), piezas, maximo: null, partidaEntregaId: null, paciente: null }]);
    this.medicamento.set(null);
    this.piezasSinPaciente = null;
  }

  private juntar(nuevos: RenglonAlta[]): void {
    this.paso.set('CAPTURA');
    this.mensaje.set(null);
    this.lista.update((l) => {
      const mapa = new Map(l.map((r) => [r.llave, r]));
      for (const n of nuevos) mapa.set(n.llave, mapa.has(n.llave) ? { ...n, piezas: mapa.get(n.llave)!.piezas + n.piezas } : n);
      return [...mapa.values()];
    });
  }

  quitar(llave: string): void {
    this.lista.update((l) => l.filter((r) => r.llave !== llave));
  }

  finalizar(): void {
    if (this.falta() || this.guardando()) return;
    this.guardando.set(true);
    const pestana = pestanaParaImprimir();
    const conPaciente = this.lista().find((r) => r.paciente);
    const [nombre, exp] = (conPaciente?.paciente ?? '').split(' · Exp. ');
    this.api
      .registrarAlta({
        motivo: this.motivo().trim(),
        paciente: nombre || null,
        expediente: exp || null,
        partidas: this.lista().map((r) => ({ partidaEntregaId: r.partidaEntregaId, clave: r.clave, lote: r.lote, piezas: r.piezas })),
      })
      .subscribe({
        next: (hojas) => {
          this.guardando.set(false);
          const folio = hojas[0]?.folio;
          this.mensaje.set({ tipo: 'ok', texto: `Alta A-${String(folio).padStart(6, '0')} registrada: ${this.totalPiezas()} piezas regresaron al inventario.` });
          this.lista.set([]);
          this.motivo.set('');
          this.paso.set('CAPTURA');
          this.cargarAltas();
          this.cargarSurtidos();
          if (folio) this.imprimir(folio, pestana);
          else pestana?.close();
        },
        error: (e) => {
          this.guardando.set(false);
          pestana?.close();
          this.mensaje.set({ tipo: 'error', texto: mensajeDeError(e, 'No se registró el alta. No se guardó nada.') });
        },
      });
  }

  imprimir(folio: number, pestana?: Window | null): void {
    abrirEn(`/farmacia/hospitalizacion/imprimir/bajas?alta=${folio}`, pestana);
  }

  fechaHora(valor: string): string {
    return new Date(valor).toLocaleString('es-MX', { dateStyle: 'short', timeStyle: 'short' });
  }
}
