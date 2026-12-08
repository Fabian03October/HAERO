import { Paginacion, Paginador } from '../../shared/paginador/paginador';
import { Component, ElementRef, computed, inject, signal, viewChild } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { DatePipe } from '@angular/common';
import { ROL_ETIQUETA, Session } from '../../auth/session';
import { firstValueFrom } from 'rxjs';
import { Topbar } from '../../shared/topbar/topbar';
import { Sidebar } from '../../shared/sidebar/sidebar';
import { FARMACIA_MENU } from '../farmacia-nav';
import { FarmaciaApi } from '../farmacia-api';
import { AlmacenApi, ESTATUS_SOLICITUD_TEXTO, EstatusSolicitud, Medicamento, Solicitud, folioPedido, folioSolicitud, mensajeDeError, solicitudAbierta } from '../../almacen/almacen-api';
import { Notificaciones } from '../../shared/notificaciones/notificaciones';
import { coincide, coincideClave, resolverClave } from '../../shared/buscar';

type Unidad = 'CAJA' | 'PAQUETE';

/** Un renglón del pedido que se está armando (carrito). */
interface Renglon {
  clave: string;
  nombre: string;
  presentacion: string;
  cantidad: number;
  unidad: Unidad;
}

/** Un resultado del buscador; `motivo` explica por qué se sugiere (más pedidos / recientes). */
interface Resultado {
  medicamento: Medicamento;
  motivo?: string;
}

/** Las solicitudes de un mismo pedido (o una suelta de antes de los pedidos). */
interface GrupoPedido {
  llave: string;
  pedidoId: number | null;
  folio: string;
  fecha: string;
  solicitadoPor: string | null;
  mio: boolean;
  solicitudes: Solicitud[];
  estatus: EstatusSolicitud;
  atendidas: number;
  solicitadas: number;
  abiertas: number;
}

// Máximo de resultados del buscador: nunca se muestra todo el catálogo.
const MAX_RESULTADOS = 8;
// Sugerencias al entrar al campo vacío.
const MAX_FRECUENTES = 5;
const MAX_RECIENTES = 3;
const DIAS_FRECUENTES = 30;
// Un código de barras de caja: solo números, 8 o más (las claves llevan puntos).
const ES_CODIGO = /^\d{8,}$/;

// Farmacia · Solicitudes a Almacén (HU13, HU39, HU40). Diseño "buscador y carrito":
// se busca por clave, parte de la clave o nombre (máximo 8 resultados), al entrar al campo
// salen los más pedidos y los recientes, y el lector de código agrega la caja directo.
// El pedido se arma en el carrito y se manda completo. Abajo, el seguimiento del área
// agrupado por pedido: todo el personal de Farmacia ve los de todos, con quién los pidió.
@Component({
  selector: 'app-solicitudes-farmacia',
  imports: [Paginador, FormsModule, DatePipe, Topbar, Sidebar],
  templateUrl: './solicitudes-farmacia.html',
  styleUrls: [
    '../../almacen/recepcion-almacen/recepcion-almacen.css',
    '../../almacen/recepcion-almacen/recepcion-comun.css',
    '../../almacen/despacho/despacho-comun.css',
    './solicitudes-farmacia.css',
  ],
})
export class SolicitudesFarmacia {
  protected readonly session = inject(Session);
  private readonly notificaciones = inject(Notificaciones);
  private readonly api = inject(AlmacenApi);
  private readonly farmaciaApi = inject(FarmaciaApi);
  protected readonly rolEtiqueta = ROL_ETIQUETA;
  protected readonly estadoTexto = ESTATUS_SOLICITUD_TEXTO;
  protected readonly folio = folioSolicitud;
  protected readonly folioPedido = folioPedido;
  protected readonly abierta = solicitudAbierta;
  readonly items = FARMACIA_MENU;

  private readonly campoBuscar = viewChild<ElementRef<HTMLInputElement>>('campoBuscar');

  readonly solicitudes = signal<Solicitud[]>([]);
  readonly cargando = signal(true);
  readonly enviando = signal(false);
  readonly enEspera = computed(() => this.solicitudes().filter((item) => solicitudAbierta(item.estatus)).length);
  readonly solicitante = computed(() => this.session.usuarioActual()?.nombreCompleto ?? '');
  private readonly miUsuario = computed(() => this.session.usuarioActual()?.nombreUsuario ?? '');

  readonly mensaje = signal('');
  readonly tipoMensaje = signal<'success' | 'error'>('success');

  // Solo se pueden pedir claves dadas de alta en SICOMED (con código de barras): las demás no tienen inventario aquí.
  readonly catalogo = signal<Medicamento[]>([]);

  constructor() {
    this.recargar();
    this.api.listarMedicamentos().subscribe({ next: (lista) => this.catalogo.set(lista.filter((item) => item.dadoDeAlta)), error: () => {} });
  }

  esMia(solicitud: Solicitud): boolean {
    return solicitud.solicitadoPorUsuario === this.miUsuario();
  }

  // ---------------- Buscador ----------------

  readonly texto = signal('');
  readonly abierto = signal(false);
  readonly resaltado = signal(0);
  // Cuántas cajas se agregan de cada resultado (se cambia en el mismo resultado).
  readonly cantidades = signal<Record<string, number>>({});
  unidad: Unidad = 'CAJA';
  readonly buscandoCodigo = signal(false);

  /** Lo que Farmacia pidió más en los últimos 30 días y lo que yo pedí hace poco. */
  readonly sugerencias = computed<Resultado[]>(() => {
    const porClave = new Map(this.catalogo().map((m) => [m.clave, m]));
    const limite = Date.now() - DIAS_FRECUENTES * 86_400_000;
    const conteo = new Map<string, number>();
    for (const s of this.solicitudes()) {
      if (new Date(s.fecha).getTime() >= limite && porClave.has(s.clave)) conteo.set(s.clave, (conteo.get(s.clave) ?? 0) + 1);
    }
    const frecuentes = [...conteo.entries()]
      .sort((a, b) => b[1] - a[1])
      .slice(0, MAX_FRECUENTES)
      .map(([clave, veces]) => ({ medicamento: porClave.get(clave)!, motivo: `Pedido ${veces} ${veces === 1 ? 'vez' : 'veces'} este mes` }));
    const yaEstan = new Set(frecuentes.map((r) => r.medicamento.clave));
    const recientes: Resultado[] = [];
    for (const s of this.solicitudes()) {
      if (recientes.length >= MAX_RECIENTES) break;
      const m = porClave.get(s.clave);
      if (!m || !this.esMia(s) || yaEstan.has(s.clave)) continue;
      yaEstan.add(s.clave);
      recientes.push({ medicamento: m, motivo: `Lo pediste el ${new Date(s.fecha).toLocaleDateString('es-MX', { day: '2-digit', month: '2-digit' })}` });
    }
    return [...frecuentes, ...recientes];
  });

  /** Todo lo que coincide con lo escrito (por clave, parte de la clave o nombre). */
  private readonly coincidencias = computed(() => {
    const buscado = this.texto().trim();
    if (!buscado) return [];
    return this.catalogo().filter(
      (m) => coincideClave(m.clave, buscado) || coincide(`${m.nombreGenerico} ${m.presentacion ?? ''}`, buscado),
    );
  });

  readonly resultados = computed<Resultado[]>(() =>
    this.texto().trim() ? this.coincidencias().slice(0, MAX_RESULTADOS).map((medicamento) => ({ medicamento })) : this.sugerencias(),
  );
  readonly restantes = computed(() => Math.max(0, this.coincidencias().length - MAX_RESULTADOS));
  readonly pareceCodigo = computed(() => ES_CODIGO.test(this.texto().trim()));

  escribir(valor: string): void {
    this.texto.set(valor);
    this.resaltado.set(0);
    this.abierto.set(true);
  }

  cantidadDe(clave: string): number {
    return this.cantidades()[clave] ?? 1;
  }

  cambiarCantidad(clave: string, valor: number): void {
    const cantidad = Math.max(1, Math.floor(Number(valor) || 1));
    this.cantidades.update((actual) => ({ ...actual, [clave]: cantidad }));
  }

  teclear(evento: KeyboardEvent): void {
    const lista = this.resultados();
    switch (evento.key) {
      case 'ArrowDown':
        evento.preventDefault();
        this.abierto.set(true);
        this.resaltado.update((i) => Math.min(i + 1, Math.max(lista.length - 1, 0)));
        break;
      case 'ArrowUp':
        evento.preventDefault();
        this.resaltado.update((i) => Math.max(i - 1, 0));
        break;
      case 'Escape':
        this.abierto.set(false);
        break;
      case 'Enter': {
        evento.preventDefault();
        const texto = this.texto().trim();
        // El lector de código manda los números y Enter: si no es una clave, se busca como código de caja.
        if (ES_CODIGO.test(texto) && !resolverClave(texto, this.catalogo().map((m) => m.clave))) {
          this.agregarPorCodigo(texto);
          return;
        }
        const elegido = lista[this.resaltado()];
        if (elegido && (texto || this.abierto())) this.agregar(elegido.medicamento);
        break;
      }
    }
  }

  /** Cierra la lista solo si el cursor sale del buscador (no al pasar a la cantidad de un resultado). */
  salir(evento: FocusEvent, caja: HTMLElement): void {
    const destino = evento.relatedTarget as Node | null;
    if (!destino || !caja.contains(destino)) this.abierto.set(false);
  }

  private agregarPorCodigo(codigo: string): void {
    this.buscandoCodigo.set(true);
    this.farmaciaApi.codigoMedicamento(codigo).subscribe({
      next: (encontrado) => {
        this.buscandoCodigo.set(false);
        const medicamento = this.catalogo().find((m) => m.clave === encontrado.clave);
        if (!medicamento) {
          this.mostrarMensaje(`El código es de la clave ${encontrado.clave}, pero no está dada de alta en el Almacén.`, 'error');
          return;
        }
        this.agregar(medicamento, 1, true);
      },
      error: () => {
        this.buscandoCodigo.set(false);
        this.mostrarMensaje('Ese código de barras no es de ninguna clave de SICOMED. Busca el medicamento por clave o nombre.', 'error');
      },
    });
  }

  // ---------------- Carrito (HU39) ----------------

  readonly renglones = signal<Renglon[]>([]);
  readonly totalCajasPedido = computed(() => this.renglones().filter((r) => r.unidad === 'CAJA').reduce((total, r) => total + r.cantidad, 0));
  readonly totalPaquetesPedido = computed(() => this.renglones().filter((r) => r.unidad === 'PAQUETE').reduce((total, r) => total + r.cantidad, 0));

  /** Agrega la clave al carrito; si ya estaba, suma la cantidad. `escaneada`: vino del lector (suma 1). */
  async agregar(medicamento: Medicamento, cantidad = this.cantidadDe(medicamento.clave), escaneada = false): Promise<void> {
    const clave = medicamento.clave;
    const unidad = this.unidad;
    const yaEsta = this.renglones().find((r) => r.clave === clave);
    if (yaEsta && yaEsta.unidad !== unidad) {
      this.mostrarMensaje(`La clave ${clave} ya está en el pedido por ${yaEsta.unidad === 'CAJA' ? 'cajita' : 'caja grande'}; pídela igual o quítala primero.`, 'error');
      return;
    }

    // Si alguien del área ya pidió esa clave y Almacén no la ha surtido completa, se avisa antes.
    const abierta = this.solicitudes().find((item) => item.clave === clave && solicitudAbierta(item.estatus));
    if (abierta && !yaEsta) {
      const quien = this.esMia(abierta) ? 'por ti' : `por ${abierta.solicitadoPor ?? 'otro usuario de Farmacia'}`;
      const cuando = new Date(abierta.fecha).toLocaleString('es-MX', { day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit', hour12: false });
      const pedir = await this.notificaciones.confirmar({
        titulo: 'Ya hay una solicitud de esta clave',
        mensaje:
          `${folioSolicitud(abierta.id)} pidió ${abierta.paquetes && !abierta.cajasPorPaquete ? abierta.paquetes + ' paquetes' : abierta.cantidadSolicitada + ' cajas'} de ${abierta.nombreGenerico || clave}, hecha ${quien} el ${cuando}. ` +
          `Está ${ESTATUS_SOLICITUD_TEXTO[abierta.estatus].toLowerCase()} (${abierta.cantidadAtendida} de ${abierta.cantidadSolicitada} atendidas). ¿Pedir de todos modos?`,
        textoAceptar: 'Sí, pedir otra',
        textoCancelar: 'No, cancelar',
      });
      if (!pedir) return;
    }

    this.renglones.update((lista) =>
      yaEsta
        ? lista.map((r) => (r.clave === clave ? { ...r, cantidad: r.cantidad + cantidad } : r))
        : [...lista, { clave, nombre: medicamento.nombreGenerico, presentacion: medicamento.presentacion, cantidad, unidad }],
    );
    this.mensaje.set('');
    this.texto.set('');
    this.resaltado.set(0);
    // Primero el cursor regresa al buscador (eso abre la lista) y luego se cierra: listo para la siguiente clave.
    this.campoBuscar()?.nativeElement.focus();
    this.abierto.set(false);
    this.cantidades.update((actual) => {
      const { [clave]: _quitada, ...resto } = actual;
      return resto;
    });
    if (escaneada) this.mostrarMensaje(`Se agregó 1 ${unidad === 'CAJA' ? 'cajita' : 'caja grande'} de ${medicamento.nombreGenerico}.`, 'info');
  }

  cambiarRenglon(clave: string, cantidad: number): void {
    const valor = Math.max(1, Math.floor(Number(cantidad) || 1));
    this.renglones.update((lista) => lista.map((r) => (r.clave === clave ? { ...r, cantidad: valor } : r)));
  }

  quitarRenglon(clave: string): void {
    this.renglones.update((lista) => lista.filter((r) => r.clave !== clave));
  }

  resumenPedido(): string {
    const partes = [];
    if (this.totalCajasPedido()) partes.push(`${this.totalCajasPedido()} ${this.totalCajasPedido() === 1 ? 'cajita' : 'cajitas'}`);
    if (this.totalPaquetesPedido()) partes.push(`${this.totalPaquetesPedido()} ${this.totalPaquetesPedido() === 1 ? 'caja grande' : 'cajas grandes'}`);
    return partes.join(' y ');
  }

  enviar(): void {
    const partidas = this.renglones().map((r) => ({ clave: r.clave, cantidad: r.cantidad, unidad: r.unidad }));
    if (!partidas.length || this.enviando()) return;
    this.enviando.set(true);
    this.api.crearPedido(partidas).subscribe({
      next: (creadas) => {
        this.enviando.set(false);
        const folio = creadas[0]?.pedidoId ? folioPedido(creadas[0].pedidoId) : '';
        this.mostrarMensaje(
          `Pedido ${folio} enviado a Almacén: ${creadas.length} ${creadas.length === 1 ? 'clave' : 'claves'}, ${this.resumenPedido()}. Queda pendiente hasta que Almacén lo despache.`,
          'success', 'Pedido enviado',
        );
        this.solicitudes.set([...creadas, ...this.solicitudes()]);
        this.renglones.set([]);
        // Se abre el pedido recién enviado en el seguimiento.
        if (creadas[0]) this.abiertos.set(new Set([this.llaveDe(creadas[0])]));
      },
      error: (error) => {
        this.enviando.set(false);
        this.mostrarMensaje(mensajeDeError(error, 'No se pudo enviar el pedido.'), 'error');
      },
    });
  }

  // ---------------- Seguimiento por pedido ----------------

  readonly soloMias = signal(false);
  readonly filtroEstatus = signal<EstatusSolicitud | ''>('');
  readonly busqueda = signal('');
  readonly abiertos = signal<Set<string>>(new Set());

  private llaveDe(s: Solicitud): string {
    return s.pedidoId ? `P${s.pedidoId}` : `S${s.id}`;
  }

  /** Todas las solicitudes agrupadas por pedido; los que tienen algo pendiente van primero. */
  readonly grupos = computed<GrupoPedido[]>(() => {
    const mapa = new Map<string, Solicitud[]>();
    for (const s of this.solicitudes()) {
      const llave = this.llaveDe(s);
      mapa.set(llave, [...(mapa.get(llave) ?? []), s]);
    }
    const grupos = [...mapa.entries()].map(([llave, lista]): GrupoPedido => {
      const primera = lista[0];
      const conCajas = lista.filter((s) => !(s.paquetes && !s.cajasPorPaquete) && s.estatus !== 'CANCELADA');
      const abiertas = lista.filter((s) => solicitudAbierta(s.estatus)).length;
      const atendidas = conCajas.reduce((total, s) => total + s.cantidadAtendida, 0);
      return {
        llave,
        pedidoId: primera.pedidoId,
        folio: primera.pedidoId ? folioPedido(primera.pedidoId) : folioSolicitud(primera.id),
        fecha: lista.reduce((min, s) => (s.fecha < min ? s.fecha : min), primera.fecha),
        solicitadoPor: primera.solicitadoPor,
        mio: this.esMia(primera),
        solicitudes: lista,
        estatus: this.estatusDelPedido(lista, abiertas, atendidas),
        atendidas,
        solicitadas: conCajas.reduce((total, s) => total + s.cantidadSolicitada, 0),
        abiertas,
      };
    });
    return grupos.sort((a, b) => Number(b.abiertas > 0) - Number(a.abiertas > 0) || b.fecha.localeCompare(a.fecha));
  });

  private estatusDelPedido(lista: Solicitud[], abiertas: number, atendidas: number): EstatusSolicitud {
    if (abiertas) return atendidas > 0 || lista.some((s) => s.estatus === 'PARCIAL') ? 'PARCIAL' : 'PENDIENTE';
    if (lista.every((s) => s.estatus === 'CANCELADA')) return 'CANCELADA';
    if (lista.every((s) => s.estatus === 'RECHAZADA' || s.estatus === 'CANCELADA')) return 'RECHAZADA';
    return 'ATENDIDA';
  }

  private readonly gruposDeQuien = computed(() => this.grupos().filter((g) => !this.soloMias() || g.mio));

  readonly filtrosEstatus = computed(() => {
    const base = this.gruposDeQuien();
    const contar = (estatus: EstatusSolicitud) => base.filter((g) => g.estatus === estatus).length;
    return [
      { valor: '' as const, etiqueta: 'Todos', total: base.length },
      { valor: 'PENDIENTE' as const, etiqueta: 'Pendientes', total: contar('PENDIENTE') },
      { valor: 'PARCIAL' as const, etiqueta: 'Parciales', total: contar('PARCIAL') },
      { valor: 'ATENDIDA' as const, etiqueta: 'Atendidos', total: contar('ATENDIDA') },
      { valor: 'CANCELADA' as const, etiqueta: 'Cancelados', total: contar('CANCELADA') },
      { valor: 'RECHAZADA' as const, etiqueta: 'No se pueden surtir', total: contar('RECHAZADA') },
    ];
  });

  readonly gruposFiltrados = computed(() => {
    const texto = this.busqueda().trim();
    return this.gruposDeQuien().filter((g) => {
      if (this.filtroEstatus() && g.estatus !== this.filtroEstatus()) return false;
      if (!texto) return true;
      return g.solicitudes.some((s) =>
        coincide(`${g.folio} ${folioSolicitud(s.id)} ${s.nombreGenerico} ${s.solicitadoPor ?? ''}`, texto) || coincideClave(s.clave, texto),
      );
    });
  });

  // Por páginas: la lista crece con el tiempo.
  readonly pagPedidos = new Paginacion(() => this.gruposFiltrados());

  alternar(llave: string): void {
    this.abiertos.update((actual) => {
      const nuevo = new Set(actual);
      if (nuevo.has(llave)) nuevo.delete(llave);
      else nuevo.add(llave);
      return nuevo;
    });
  }

  avance(g: GrupoPedido): number {
    return g.solicitadas ? Math.min(100, Math.round((g.atendidas / g.solicitadas) * 100)) : 0;
  }

  recargar(): void {
    this.cargando.set(true);
    this.api.solicitudesFarmacia().subscribe({
      next: (lista) => {
        // Las más recientes primero.
        this.solicitudes.set([...lista].sort((a, b) => b.fecha.localeCompare(a.fecha)));
        this.cargando.set(false);
      },
      error: (error) => {
        this.cargando.set(false);
        this.mostrarMensaje(mensajeDeError(error, 'No se pudieron cargar las solicitudes.'), 'error');
      },
    });
  }

  /** HU40: Farmacia cancela lo que ya no necesita; lo ya despachado se queda. */
  async cancelar(solicitud: Solicitud): Promise<void> {
    const confirmado = await this.notificaciones.confirmar({
      titulo: `¿Cancelar ${folioSolicitud(solicitud.id)}?`,
      mensaje:
        `Almacén ya no surtirá ${solicitud.cantidadSolicitada - solicitud.cantidadAtendida} cajas de ${solicitud.nombreGenerico || solicitud.clave}. ` +
        'Lo que ya se despachó no cambia.',
      textoAceptar: 'Sí, cancelar',
      textoCancelar: 'No',
    });
    if (!confirmado) return;
    this.api.cancelarSolicitud(solicitud.id).subscribe({
      next: () => {
        this.notificaciones.exito('Solicitud cancelada', `${folioSolicitud(solicitud.id)} ya no aparece en la bandeja de Almacén.`);
        this.recargar();
      },
      error: (error) => this.notificaciones.error(mensajeDeError(error, 'No se pudo cancelar la solicitud.')),
    });
  }

  async cancelarPedido(g: GrupoPedido): Promise<void> {
    if (!g.pedidoId) return;
    const confirmado = await this.notificaciones.confirmar({
      titulo: `¿Cancelar todo el pedido ${g.folio}?`,
      mensaje: `Se cancelan las ${g.abiertas} claves que siguen pendientes. Lo que ya se despachó no cambia.`,
      textoAceptar: 'Sí, cancelar el pedido',
      textoCancelar: 'No',
    });
    if (!confirmado) return;
    this.api.cancelarPedido(g.pedidoId).subscribe({
      next: () => {
        this.notificaciones.exito('Pedido cancelado', `${g.folio} ya no aparece en la bandeja de Almacén.`);
        this.recargar();
      },
      error: (error) => this.notificaciones.error(mensajeDeError(error, 'No se pudo cancelar el pedido.')),
    });
  }

  // El mismo vale que imprime Almacén: lo entregado y lo que no se surtió con su motivo.
  readonly generandoVale = signal(false);

  async imprimirVale(pedidoId: number, formato: 'pdf' | 'excel' = 'pdf'): Promise<void> {
    if (this.generandoVale()) return;
    this.generandoVale.set(true);
    try {
      const { cargarLogo, armarValePedido, descargarValePedido } = await import('../../almacen/despacho/salidas-registradas/comprobante-salidas');
      const vale = await firstValueFrom(this.api.valePedido(pedidoId, 'farmacia'));
      const quien = this.session.usuarioActual()?.nombreCompleto ?? '';
      if (formato === 'pdf') {
        descargarValePedido(folioPedido(pedidoId), vale, quien, await cargarLogo());
      } else {
        const { descargarExcel } = await import('../../shared/reporte-excel');
        await descargarExcel(armarValePedido(folioPedido(pedidoId), vale, quien, await cargarLogo()), `vale-${folioPedido(pedidoId)}-${new Date().toLocaleDateString('en-CA')}`);
      }
    } catch {
      this.notificaciones.error('No se pudo generar el vale. Intenta de nuevo.');
    } finally {
      this.generandoVale.set(false);
    }
  }

  private mostrarMensaje(texto: string, tipo: 'success' | 'error' | 'info', titulo = 'Listo'): void {
    // Lo que sí se hizo se avisa con un popup; errores e indicaciones se quedan junto al buscador.
    if (tipo === 'success') {
      this.mensaje.set('');
      this.notificaciones.exito(titulo, texto);
      return;
    }
    this.mensaje.set(texto);
    this.tipoMensaje.set(tipo === 'info' ? 'success' : 'error');
  }
}
