import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { DatePipe } from '@angular/common';
import { ActivatedRoute } from '@angular/router';
import { DIAS_PEDIDO_VIGENTE, Pedido, PedidosAlmacen } from '../../pedidos-almacen';
import { Paginacion, Paginador } from '../../../shared/paginador/paginador';
import { AlmacenApi, mensajeDeError } from '../../almacen-api';
import { Notificaciones } from '../../../shared/notificaciones/notificaciones';

// AHORA: pendientes con entrega reciente o próxima (lo que de verdad se espera). POR_RECIBIR:
// todo lo que Intelisis tiene pendiente del último año, aunque sea viejo.
type FiltroPedidos = 'AHORA' | 'POR_RECIBIR' | 'RECIBIDOS' | 'CANCELADOS' | 'TODOS';
const FILTROS: FiltroPedidos[] = ['AHORA', 'POR_RECIBIR', 'RECIBIDOS', 'CANCELADOS', 'TODOS'];

// Se pinta por páginas: Intelisis trae cientos de pedidos del último año.

// Recepción · Pedidos (HU22), solo consulta. Los pedidos se leen de Intelisis, con
// su contrato y entrega comprometida; ahí se capturan y se cancelan. SICOMED muestra
// aparte lo que Almacén recibió físicamente contra cada pedido.
@Component({
  selector: 'app-pedidos-recepcion',
  imports: [FormsModule, DatePipe, Paginador],
  host: { '(document:keydown.escape)': 'citaPara.set(null); cerrarDetalle()' },
  templateUrl: './pedidos-recepcion.html',
  styleUrls: ['../recepcion-comun.css', './pedidos-recepcion.css'],
})
export class PedidosRecepcion {
  protected readonly pedidos = inject(PedidosAlmacen);
  protected readonly diasVigente = DIAS_PEDIDO_VIGENTE;

  constructor() {
    this.pedidos.recargar();
  }

  // Se puede abrir en un filtro desde otra pantalla (?filtro=AHORA, como el cuadro del Inicio).
  private readonly filtroInicial = inject(ActivatedRoute).snapshot.queryParamMap.get('filtro') as FiltroPedidos | null;
  readonly filtroEstado = signal<FiltroPedidos>(this.filtroInicial && FILTROS.includes(this.filtroInicial) ? this.filtroInicial : 'AHORA');
  readonly busqueda = signal('');

  // Pedido abierto en el detalle.
  readonly detalleId = signal<number | null>(null);
  readonly detalle = computed(() => this.pedidos.pedidos().find((pedido) => pedido.id === this.detalleId()) ?? null);

  verDetalle(pedido: Pedido): void {
    this.detalleId.set(pedido.id);
  }

  cerrarDetalle(): void {
    this.detalleId.set(null);
  }

  // Agendar cita con el proveedor: cualquier pedido, de Intelisis o de SICOMED, en cualquier estado.
  private readonly api = inject(AlmacenApi);
  private readonly notificaciones = inject(Notificaciones);
  readonly citaPara = signal<Pedido | null>(null);
  readonly guardandoCita = signal(false);
  citaFechaHora = '';
  citaNotas = '';

  abrirCita(pedido: Pedido): void {
    this.citaFechaHora = '';
    this.citaNotas = '';
    this.citaPara.set(pedido);
  }

  agendar(): void {
    const pedido = this.citaPara();
    if (!pedido || !this.citaFechaHora) {
      this.notificaciones.error('Elige el día y la hora de la cita.', 'Falta la fecha');
      return;
    }
    this.guardandoCita.set(true);
    this.api.agendarCita(pedido.id, this.citaFechaHora, this.citaNotas.trim()).subscribe({
      next: () => {
        this.guardandoCita.set(false);
        this.citaPara.set(null);
        this.notificaciones.exito('Cita agendada', `Pedido ${pedido.numero}: ${this.citaFechaHora.replace('T', ' a las ')}. Aparece en la Agenda de proveedores.`);
      },
      error: (error) => {
        this.guardandoCita.set(false);
        this.notificaciones.error(mensajeDeError(error, 'No se pudo agendar la cita.'), 'No se agendó');
      },
    });
  }

  avance(pedido: Pedido): number {
    // Lo recibido según Intelisis (Almacén no siempre registra la entrada en SICOMED).
    return pedido.cajasEsperadas ? Math.min(100, Math.round((pedido.cajasRecibidasIntelisis / pedido.cajasEsperadas) * 100)) : 0;
  }

  /** La entrega comprometida ya pasó y el pedido sigue por recibir. */
  vencido(pedido: Pedido): boolean {
    const estado = this.pedidos.estadoTexto(pedido);
    return !!pedido.fechaEntrega && (estado === 'Pendiente' || estado === 'Parcial') && pedido.fechaEntrega < new Date().toLocaleDateString('en-CA');
  }

  readonly filtros = computed(() => {
    const todos = this.pedidos.pedidos();
    const contar = (filtro: FiltroPedidos) => todos.filter((pedido) => this.cumpleEstado(pedido, filtro)).length;
    return [
      { valor: 'AHORA' as const, etiqueta: 'Por recibir ahora', total: contar('AHORA') },
      { valor: 'POR_RECIBIR' as const, etiqueta: 'Pendientes en Intelisis (todos)', total: contar('POR_RECIBIR') },
      { valor: 'RECIBIDOS' as const, etiqueta: 'Recibidos', total: contar('RECIBIDOS') },
      { valor: 'CANCELADOS' as const, etiqueta: 'Cancelados', total: contar('CANCELADOS') },
      { valor: 'TODOS' as const, etiqueta: 'Todos', total: todos.length },
    ];
  });

  readonly pedidosFiltrados = computed(() => {
    const texto = this.busqueda().trim().toLowerCase();
    return this.pedidos.pedidos().filter((pedido) => {
      if (!this.cumpleEstado(pedido, this.filtroEstado())) return false;
      if (!texto) return true;
      const partidas = pedido.partidas.map((partida) => `${partida.clave} ${partida.nombreGenerico} ${partida.cucop ?? ''} ${partida.ordenSuministro ?? ''}`).join(' ');
      // La fecha se busca como se ve en la tabla (06/10/2026) y como AAAA-MM-DD.
      const [anio, mes, dia] = pedido.fecha.slice(0, 10).split('-');
      return `${pedido.numero} ${dia}/${mes}/${anio} ${pedido.fecha} ${pedido.proveedor} ${pedido.contrato ?? ''} ${partidas}`.toLowerCase().includes(texto);
    });
  });

  readonly pag = new Paginacion(() => this.pedidosFiltrados());
  readonly visibles = this.pag.visibles;

  elegirFiltro(filtro: FiltroPedidos): void {
    this.filtroEstado.set(filtro);
    this.pag.reiniciar();
  }

  buscar(texto: string): void {
    this.busqueda.set(texto);
    this.pag.reiniciar();
  }

  private cumpleEstado(pedido: Pedido, filtro: FiltroPedidos): boolean {
    const estado = this.pedidos.estadoTexto(pedido);
    if (filtro === 'AHORA') return this.pedidos.esPorRecibirAhora(pedido);
    if (filtro === 'POR_RECIBIR') return estado === 'Pendiente' || estado === 'Parcial';
    if (filtro === 'RECIBIDOS') return estado === 'Recibido';
    if (filtro === 'CANCELADOS') return estado === 'Cancelado';
    return true;
  }
}
