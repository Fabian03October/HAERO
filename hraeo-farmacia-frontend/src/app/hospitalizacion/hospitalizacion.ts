import { Paginacion, Paginador } from '../shared/paginador/paginador';
import { Observable } from 'rxjs';
import { Component, DestroyRef, ElementRef, computed, inject, signal, viewChild } from '@angular/core';
import { Router } from '@angular/router';
import { FormsModule } from '@angular/forms';
import { NgTemplateOutlet } from '@angular/common';
import { ROL_ETIQUETA, Session } from '../auth/session';
import { Topbar } from '../shared/topbar/topbar';
import { ItemMenu, Sidebar } from '../shared/sidebar/sidebar';
import { mensajeDeError } from '../almacen/almacen-api';
import { EscanerCamara } from '../shared/escaner-camara/escaner-camara';
import { leerGs1 } from '../shared/gs1';
import { FARMACIA_MENU } from '../farmacia/farmacia-nav';

import { MarcaSeguridad } from '../shared/marca-seguridad/marca-seguridad';
import { ClaveHermana, EntregaPrevia, FarmaciaApi, LoteFarmacia } from '../farmacia/farmacia-api';
import { CambiarClave, ClaveCambiada } from '../farmacia/cambiar-clave/cambiar-clave';
import { SeguridadMedicamentos } from '../shared/seguridad-medicamentos';
import { CantidadPiezas } from '../shared/cantidad-piezas/cantidad-piezas';
import {
  AreaHospitalizacion,
  CamaCarrito,
  CamaHospitalizacion,
  Carrito,
  CandidatoCarrito,
  DetalleCama,
  EstadoHospitalizacion,
  EscaneoCarrito,
  EstadoLinea,
  EventoHospitalizacion,
  HistorialCama,
  HojaBaja,
  HospitalizacionApi,
  LineaCarrito,
  TipoEvento,
  IndicacionEstancia,
  SurtidoDiaAnterior,
  llaveIndicacion,
} from './hospitalizacion-api';
import { coincide } from '../shared/buscar';

// Cada cuánto se vuelve a pedir la foto al backend (el backend lee Intelisis cada 5 minutos).
const RECARGA_MS = 60_000;
// Área que usó esta computadora la última vez: así no se abre sola la de más pacientes y nadie surte en otra sin darse cuenta.
const AREA_STORAGE_KEY = 'hospitalizacion.area';

// Mapa de camas → Indicaciones del área (imprimir) → Carrito del área (surtir) → Resumen (finalizar). Surtidos: reimprimir.
type Vista = 'MAPA' | 'INDICACIONES' | 'CARRITO' | 'SURTIDOS';
// Indicación elegida en el historial o en las del día: renglón extra en la tarjeta del paciente (no se descuenta hasta surtirlo).
export interface RenglonExtra {
  llave: string;
  clave: string;
  medicamento: string;
  posologia: string | null;
  indicado: string | null;
  // Día en que se surte: hoy (carrito abierto) o un día anterior (carrito de ese día).
  fecha: string;
  min: string;
  max: string;
  // La clave que indicó el médico, si Farmacia la cambió después de meter el renglón.
  claveIndicada?: string;
}
// Candidato con lo que el carrito necesita saber de un renglón extra.
type Candidato = CandidatoCarrito & { historial?: boolean; fecha?: string; llaveExtra?: string };

// Hospitalización: camas por área con quién está, sus medicamentos y las novedades que SICOMED
// detecta en Intelisis (ingresos, egresos, cambios de cama, medicamentos nuevos o suspendidos).
// La usan Farmacia y Supervisión; son datos clínicos bajo las políticas de uso y privacidad, y
// abrir el detalle de una cama queda registrado.
import { abrirEn, abrirHojaBaja, pestanaParaImprimir, ultimaHoja } from '../farmacia/hojas-baja/abrir-hoja-baja';
import { BuscadorMedicamento } from '../farmacia/buscador-medicamento/buscador-medicamento';
import { Medicamento } from '../almacen/almacen-api';
import { Notificaciones } from '../shared/notificaciones/notificaciones';
@Component({
  selector: 'app-hospitalizacion',
  imports: [NgTemplateOutlet, CantidadPiezas, Paginador, MarcaSeguridad, FormsModule, Topbar, Sidebar, EscanerCamara, BuscadorMedicamento, CambiarClave],
  templateUrl: './hospitalizacion.html',
  styleUrls: ['../farmacia/panel-farmacia/panel-farmacia.css', '../farmacia/farmacia-comun.css', './hospitalizacion.css'],
})
export class Hospitalizacion {
  // Por páginas: la lista crece con el tiempo.
  readonly pagHojas = new Paginacion(() => this.hojasFiltradas());

  protected readonly session = inject(Session);
  protected readonly rolEtiqueta = ROL_ETIQUETA;
  private readonly api = inject(HospitalizacionApi);
  // Piezas por caja de cada clave: un escaneo cuenta hasta una caja completa.
  private readonly catalogo = inject(SeguridadMedicamentos);
  private readonly farmaciaApi = inject(FarmaciaApi);
  // Lo que ya salió de esta clave para el paciente por Quimio o Ventanilla en los últimos 7 días (solo aviso).
  readonly previasCarrito = signal<EntregaPrevia[]>([]);

  // Hospitalización la usa solo Farmacia.
  readonly items: ItemMenu[] = FARMACIA_MENU;
  private readonly router = inject(Router);
  private readonly notificaciones = inject(Notificaciones);

  readonly areas = signal<AreaHospitalizacion[]>([]);
  readonly area = signal<string>('');
  readonly camas = signal<CamaHospitalizacion[]>([]);
  readonly novedades = signal<EventoHospitalizacion[]>([]);
  readonly estado = signal<EstadoHospitalizacion | null>(null);
  readonly detalle = signal<DetalleCama | null>(null);
  readonly camaElegida = signal<string | null>(null);

  readonly vista = signal<Vista>('MAPA');
  readonly busqueda = signal('');
  readonly cargando = signal(true);
  readonly cargandoDetalle = signal(false);
  readonly error = signal('');

  // ---------- Carrito del día ----------
  readonly puedeSurtir = this.session.usuarioActual()?.rol === 'FARMACIA';
  // Indicaciones: buscar paciente (cama, expediente o nombre) y elegir a quién imprimir.
  readonly busquedaCarrito = signal('');
  readonly elegidosImprimir = signal<Set<number>>(new Set());
  readonly terminando = signal(false);
  readonly carrito = signal<Carrito | null>(null);
  // HU42: caja con un código que SICOMED no conoce; se elige de qué medicamento pendiente es.
  readonly codigoDesconocido = signal<{ codigo: string; lote?: string } | null>(null);
  readonly filtroDesconocido = signal('');
  readonly clavesPendientes = computed(() => {
    const filtro = this.filtroDesconocido().trim().toLowerCase();
    const unicas = new Map<string, string>();
    for (const cama of this.carrito()?.camas ?? []) {
      for (const linea of cama.lineas) {
        if (linea.estado === 'PENDIENTE' && linea.clave && linea.enCatalogo) unicas.set(linea.clave, linea.medicamento ?? linea.clave);
      }
    }
    return [...unicas.entries()]
      .map(([clave, medicamento]) => ({ clave, medicamento }))
      .filter((c) => !filtro || c.clave.toLowerCase().includes(filtro) || c.medicamento.toLowerCase().includes(filtro))
      .sort((a, b) => a.medicamento.localeCompare(b.medicamento));
  });
  codigoEscaneado = '';
  readonly camaraAbierta = signal(false);
  // Caja escaneada (o renglón elegido) esperando que se confirmen paciente y piezas.
  readonly porSurtir = signal<EscaneoCarrito | null>(null);
  readonly candidato = signal<Candidato | null>(null);
  readonly piezas = signal<number | null>(null);
  readonly surtiendo = signal(false);
  readonly mensajeCarrito = signal('');
  readonly tipoMensajeCarrito = signal<'info' | 'error' | 'warn'>('info');
  // Historial de cada paciente del carrito (toda la estancia): da el 🕘 con lo pendiente de días anteriores y la ventana.
  readonly historiales = signal<Map<number, HistorialCama>>(new Map());
  // Ventana abierta: historial de indicaciones o las del día, de un paciente.
  readonly modal = signal<{ idIngreso: number; tipo: 'HISTORIAL' | 'DIA' } | null>(null);
  // Indicaciones marcadas para imprimir, por paciente (de su historial y del día juntas: una hoja por paciente).
  readonly seleccionImprimir = signal<Map<number, Set<string>>>(new Map());
  // Renglones agregados desde el historial o las del día a la tarjeta del paciente en el carrito.
  readonly extras = signal<Map<number, RenglonExtra[]>>(new Map());
  // Lotes de Farmacia por clave (FEFO primero) y el que se eligió a mano en un renglón ("idIngreso|clave").
  readonly lotes = signal<Map<string, LoteFarmacia[]>>(new Map());
  readonly loteElegido = signal<Map<string, string>>(new Map());
  readonly resumenAbierto = signal(false);
  private readonly campoCodigo = viewChild<ElementRef<HTMLInputElement>>('campoCodigo');

  // Paciente elegido en el mapa (Surtir / Indicaciones): sale hasta arriba y resaltado, con todos los demás del área debajo.
  readonly pacienteArriba = signal<number | null>(null);
  private primeroArriba<T extends { idIngreso: number }>(lista: T[]): T[] {
    const id = this.pacienteArriba();
    return id === null ? lista : [...lista.filter((c) => c.idIngreso === id), ...lista.filter((c) => c.idIngreso !== id)];
  }

  // Carrito: los que siguen en cama con algo de hoy o con renglones agregados del historial (los egresados van en su aviso).
  // Con pacientes marcados en el paso 1 solo salen esos; sin marcar, todos.
  readonly camasCarrito = computed(() => {
    const extras = this.extras();
    const elegidos = this.elegidosImprimir();
    return this.primeroArriba((this.carrito()?.camas ?? []).filter((cama) => !cama.egresado && (cama.lineas.length || extras.get(cama.idIngreso)?.length)
      && (!elegidos.size || elegidos.has(cama.idIngreso))));
  });

  // Panel 🛒: lo que ya está en el carrito, renglón por renglón (incluye lo cancelado o de egresados, que se decide).
  readonly enCarrito = computed(() =>
    (this.carrito()?.camas ?? []).flatMap((cama) => cama.lineas.filter((l) => l.entregadas > 0 && l.clave).map((linea) => ({ cama, linea }))),
  );

  // Lo que llegó después de la hora de corte (surtir si urge) y lo cancelado que ya está en el carrito.
  readonly despuesDelCarrito = computed(() => {
    const carrito = this.carrito();
    if (!carrito) return { nuevos: [], suspendidos: [], egresados: [] };
    const nuevos: { cama: CamaCarrito; linea: LineaCarrito }[] = [];
    const suspendidos: { cama: CamaCarrito; linea: LineaCarrito }[] = [];
    const egresados: { cama: CamaCarrito; linea: LineaCarrito }[] = [];
    for (const cama of carrito.camas) {
      for (const linea of cama.lineas) {
        if (cama.egresado) {
          if (linea.entregadas > 0) egresados.push({ cama, linea });
          continue;
        }
        if (linea.despuesDelCierre) nuevos.push({ cama, linea });
        if (linea.estado === 'SUSPENDIDO') suspendidos.push({ cama, linea });
      }
    }
    return { nuevos, suspendidos, egresados };
  });

  // Indicaciones del área: solo pacientes en cama con indicaciones de medicamento del día (nunca uno sin ellas).
  readonly pacientesDelDia = computed(() => {
    const texto = this.busquedaCarrito();
    const lista = (this.carrito()?.camas ?? [])
      .filter((cama) => !cama.egresado && cama.lineas.some((l) => l.estado !== 'SUSPENDIDO'))
      .filter((cama) => coincide(`${cama.espacio} ${cama.paciente ?? ''} ${cama.expediente ?? ''}`, texto, cama.paciente));
    return this.primeroArriba(lista);
  });

  // Resumen: lo que hay que decidir antes de finalizar y el total por medicamento.
  readonly porDecidirLista = computed(() => [...this.despuesDelCarrito().suspendidos, ...this.despuesDelCarrito().egresados]);
  readonly porDecidir = computed(() => this.porDecidirLista().length);
  readonly totalCarrito = computed(() => {
    const totales = new Map<string, { medicamento: string; piezas: number; pacientes: number }>();
    for (const cama of this.carrito()?.camas ?? []) {
      for (const l of cama.lineas) {
        if (!l.entregadas || l.estado === 'SUSPENDIDO' || cama.egresado) continue;
        const llave = l.clave ?? l.medicamento ?? '';
        const t = totales.get(llave) ?? { medicamento: l.medicamento ?? llave, piezas: 0, pacientes: 0 };
        t.piezas += l.entregadas;
        t.pacientes += 1;
        totales.set(llave, t);
      }
    }
    return [...totales.entries()].map(([clave, t]) => ({ clave, ...t })).sort((a, b) => a.medicamento.localeCompare(b.medicamento));
  });

  // Surtidos del día: hojas por paciente (detalle en SICOMED) y bajas por volumen (las de Intelisis).
  readonly diaSurtidos = signal(new Date().toLocaleDateString('en-CA'));
  readonly filtroSurtidos = signal('');
  readonly hojasDia = signal<HojaBaja[]>([]);
  readonly bajasDia = signal<HojaBaja[]>([]);
  readonly hojasFiltradas = computed(() => {
    const texto = this.filtroSurtidos();
    return this.hojasDia().filter((h) => coincide(`${h.cama ?? ''} ${h.paciente ?? ''} ${h.expediente ?? ''}`, texto, h.paciente));
  });

  readonly estadoLineaTexto: Record<EstadoLinea, string> = {
    PENDIENTE: 'Pendiente',
    SURTIDO: 'En carrito',
    SUSPENDIDO: 'Cancelado',
  };

  readonly areaActual = computed(() => this.areas().find((a) => a.central === this.area()) ?? null);

  readonly camasFiltradas = computed(() => {
    const texto = this.busqueda().trim();
    return this.camas().filter((cama) => {
      if (!texto) return true;
      const pacientes = cama.pacientes.map((p) => `${p.nombre ?? ''} ${p.expediente ?? ''}`).join(' ');
      return coincide(`${cama.espacio} ${cama.nombre ?? ''} ${pacientes}`, texto)
        || cama.pacientes.some((p) => coincide(p.nombre ?? '', texto, p.nombre));
    });
  });

  readonly tipoTexto: Record<TipoEvento, string> = {
    INGRESO: 'Ingreso',
    EGRESO: 'Egreso',
    CAMBIO_CAMA: 'Cambio de cama',
    MEDICAMENTO_NUEVO: 'Indicación nueva',
    MEDICAMENTO_SUSPENDIDO: 'Medicamento eliminado',
    MEDICAMENTO_MODIFICADO: 'Cambio de dosis',
  };

  constructor() {
    this.catalogo.cargar();
    this.cargarAreas();
    // Se refresca solo para que los avisos aparezcan sin recargar la página.
    const reloj = setInterval(() => this.refrescar(), RECARGA_MS);
    inject(DestroyRef).onDestroy(() => clearInterval(reloj));
  }

  private cargarAreas(): void {
    this.api.areas().subscribe({
      next: (areas) => {
        this.areas.set(areas);
        // La primera vez se abre el área con más pacientes.
        if (!this.area() && areas.length) {
          const guardada = areas.find((a) => a.central === leerAreaGuardada());
          const conMas = [...areas].sort((a, b) => b.pacientes - a.pacientes)[0];
          this.elegirArea((guardada ?? conMas).central);
        }
        this.cargando.set(false);
      },
      error: (error) => {
        this.cargando.set(false);
        this.error.set(mensajeDeError(error, 'No se pudo cargar Hospitalización.'));
      },
    });
    this.api.estado().subscribe({ next: (estado) => this.estado.set(estado), error: () => this.estado.set(null) });
  }

  private refrescar(): void {
    this.cargarAreas();
    if (this.area()) this.cargarArea(this.area());
  }

  cambiarVista(vista: Vista): void {
    this.vista.set(vista);
    this.resumenAbierto.set(false);
    if (vista === 'INDICACIONES' || vista === 'CARRITO') this.cargarCarrito();
    if (vista === 'CARRITO') {
      this.cargarLotes();
      setTimeout(() => this.campoCodigo()?.nativeElement.focus());
    }
    if (vista === 'SURTIDOS') this.cargarSurtidos();
    window.scrollTo({ top: 0, behavior: 'smooth' });
  }

  cargarSurtidos(): void {
    if (!this.area()) return;
    const dia = this.diaSurtidos();
    this.api.hojasBaja(this.area(), dia).subscribe({
      next: (hojas) => this.hojasDia.set(hojas),
      error: (error) => this.error.set(mensajeDeError(error, 'No se pudieron cargar los surtidos del día.')),
    });
    this.api.bajasVolumen(this.area(), dia).subscribe({ next: (bajas) => this.bajasDia.set(bajas) });
  }

  // Piezas distintas a la dosis del día: se marca para revisarlo después (no bloquea).
  revisar(l: LineaCarrito): boolean {
    const esperadas = l.piezasDia ?? l.dosis24h;
    return l.entregadas > 0 && !!esperadas && l.entregadas !== esperadas;
  }

  alternarElegido(idIngreso: number): void {
    this.elegidosImprimir.update((actual) => {
      const nuevo = new Set(actual);
      if (nuevo.has(idIngreso)) nuevo.delete(idIngreso);
      else nuevo.add(idIngreso);
      return nuevo;
    });
  }

  // Abre en otra pestaña la hoja "Indicaciones médicas" (de todos, de unos pacientes o solo las indicaciones marcadas).
  // sel: idIngreso → indicaciones marcadas; esos pacientes salen solo con lo marcado (de cualquier día, en una hoja).
  imprimirIndicaciones(ingresos: number[] = [], sel?: Map<number, Set<string>>): void {
    const elegidas = sel && sel.size ? JSON.stringify(Object.fromEntries([...sel].map(([id, llaves]) => [id, [...llaves]]))) : null;
    const url = this.router.serializeUrl(this.router.createUrlTree(['/farmacia/hospitalizacion/imprimir/indicaciones'], {
      queryParams: { central: this.area(), ingresos: ingresos.length ? ingresos.join(',') : null, sel: elegidas },
    }));
    window.open(url, '_blank');
  }

  // Pacientes que salen con "Imprimir seleccionados": los de casilla y los que tienen indicaciones marcadas.
  readonly totalElegidos = computed(() => new Set([...this.elegidosImprimir(), ...this.seleccionImprimir().keys()]).size);
  readonly todosElegidos = computed(() => {
    const lista = this.pacientesDelDia();
    return lista.length > 0 && lista.every((c) => this.elegidosImprimir().has(c.idIngreso));
  });

  alternarTodos(marcar: boolean): void {
    this.elegidosImprimir.set(marcar ? new Set(this.pacientesDelDia().map((c) => c.idIngreso)) : new Set());
  }

  /** Sin nada elegido: todas (las que se ven con la búsqueda). Con elegidos: su hoja del día, o solo lo marcado. */
  imprimirElegidos(): void {
    const sel = this.seleccionImprimir();
    if (!this.totalElegidos()) {
      this.imprimirIndicaciones(this.busquedaCarrito().trim() ? this.pacientesDelDia().map((c) => c.idIngreso) : []);
      return;
    }
    this.imprimirIndicaciones([...this.elegidosImprimir()].filter((id) => !sel.has(id)), sel);
  }

  /** "Imprimir" de la ventana: solo lo marcado de ese paciente. */
  imprimirDelPaciente(idIngreso: number): void {
    const llaves = this.seleccionImprimir().get(idIngreso);
    if (llaves?.size) this.imprimirIndicaciones([], new Map([[idIngreso, llaves]]));
  }

  marcadaParaImprimir(idIngreso: number, i: IndicacionEstancia): boolean {
    return !!this.seleccionImprimir().get(idIngreso)?.has(llaveIndicacion(i.clave, i.medicamento, i.folio));
  }

  alternarImprimir(idIngreso: number, i: IndicacionEstancia): void {
    const llave = llaveIndicacion(i.clave, i.medicamento, i.folio);
    const mapa = new Map(this.seleccionImprimir());
    const llaves = new Set(mapa.get(idIngreso) ?? []);
    if (!llaves.delete(llave)) llaves.add(llave);
    if (llaves.size) mapa.set(idIngreso, llaves);
    else mapa.delete(idIngreso);
    this.seleccionImprimir.set(mapa);
  }

  // Hojas por paciente (ingreso opcional) o bajas por volumen (volumen = true, folio opcional), del día elegido.
  abrirBajas(opciones: { ingreso?: number | null; volumen?: boolean; folio?: number; dia?: string; ingresos?: number[]; cierre?: string },
             pestana?: Window | null): void {
    const url = this.router.serializeUrl(this.router.createUrlTree(['/farmacia/hospitalizacion/imprimir/bajas'], {
      queryParams: {
        central: this.area(),
        dia: opciones.dia ?? null,
        ingreso: opciones.ingreso ?? null,
        volumen: opciones.volumen ? 1 : null,
        folio: opciones.folio ?? null,
        ingresos: opciones.ingresos?.length ? opciones.ingresos.join(',') : null,
        cierre: opciones.cierre ?? null,
      },
    }));
    abrirEn(url, pestana);
  }

  private cargarCarrito(): void {
    if (!this.area()) return;
    this.api.carrito(this.area()).subscribe({
      next: (carrito) => {
        this.carrito.set(carrito);
        this.buscarSugerenciasClave(carrito.camas.flatMap((c) => c.lineas));
        // El 🕘 de cada tarjeta necesita su historial: se pide una vez por paciente (al surtir se refresca el suyo).
        if (this.vista() === 'INDICACIONES' || this.vista() === 'CARRITO') {
          for (const cama of carrito.camas) if (!cama.egresado && !this.historiales().has(cama.idIngreso)) this.cargarHistorial(cama.idIngreso);
        }
      },
      error: (error) => this.avisarCarrito(mensajeDeError(error, 'No se pudo cargar el carrito del área.'), 'error'),
    });
  }

  private cargarHistorial(idIngreso: number): void {
    this.api.historial(idIngreso).subscribe({
      next: (h) => this.historiales.update((m) => new Map(m).set(idIngreso, h)),
      error: (error) => this.avisarCarrito(mensajeDeError(error, 'No se pudo cargar el historial del paciente.'), 'error'),
    });
  }

  // Lotes con existencia en Farmacia, el que caduca primero arriba (es el que SICOMED propone).
  private cargarLotes(): void {
    this.farmaciaApi.existenciasEl(this.fechaSurtido()).subscribe({
      next: (lista) => {
        const mapa = new Map<string, LoteFarmacia[]>();
        for (const l of lista.filter((x) => x.piezas > 0 && (x.estado !== 'VENCIDO' || x.caducoDespues)).sort((a, b) => a.caducidad.localeCompare(b.caducidad))) {
          mapa.set(l.clave, [...(mapa.get(l.clave) ?? []), l]);
        }
        this.lotes.set(mapa);
      },
    });
  }

  lotesDe(clave: string | null): LoteFarmacia[] {
    return clave ? this.lotes().get(clave) ?? [] : [];
  }

  /** El que SICOMED toma solo: el vigente que caduca primero. */
  loteFefo(clave: string | null): LoteFarmacia | undefined {
    return this.lotesDe(clave).find((l) => !l.caducoDespues);
  }

  otrosLotes(clave: string | null): LoteFarmacia[] {
    const fefo = this.loteFefo(clave);
    return this.lotesDe(clave).filter((l) => l !== fefo);
  }

  /** Lote elegido a mano en el renglón; sin elegir, SICOMED surte por FEFO. */
  loteDe(idIngreso: number, clave: string | null): string {
    return this.loteElegido().get(`${idIngreso}|${clave}`) ?? '';
  }

  elegirLote(idIngreso: number, clave: string | null, lote: string): void {
    const mapa = new Map(this.loteElegido());
    if (lote) mapa.set(`${idIngreso}|${clave}`, lote);
    else mapa.delete(`${idIngreso}|${clave}`);
    this.loteElegido.set(mapa);
  }

  // Pistola o cámara: si el código es GS1 se usa su GTIN y su lote.
  escanear(): void {
    let codigo = this.codigoEscaneado.trim();
    if (!codigo) return;
    const gs1 = leerGs1(codigo);
    const lote = gs1?.lote;
    if (gs1?.gtin) codigo = gs1.gtin;
    this.codigoEscaneado = '';
    this.codigoDesconocido.set(null);
    this.api.escanear(this.area(), codigo, lote).subscribe({
      next: (escaneo) => {
        const elegidos = this.elegidosImprimir();
        const todos = [...escaneo.candidatos, ...this.candidatosExtra(escaneo.clave, escaneo.candidatos)];
        // Con pacientes elegidos en el paso 1, la caja solo va a ellos.
        const candidatos = elegidos.size ? todos.filter((c) => elegidos.has(c.idIngreso)) : todos;
        if (!candidatos.length) {
          this.avisarCarrito(`${escaneo.medicamento} lo tienen pendiente pacientes que no elegiste (cama ${todos.map((c) => c.espacio).join(', ')}). `
            + 'Toca "Ver todos" para surtirles.', 'warn');
          this.campoCodigo()?.nativeElement.focus();
          return;
        }
        this.prepararSurtido({ ...escaneo, candidatos }, candidatos[0]);
      },
      error: (error) => {
        this.porSurtir.set(null);
        // Nadie la tiene pendiente hoy, pero sí está en un renglón agregado del historial: va a ese paciente.
        const extra = this.extraDelMensaje(mensajeDeError(error, ''));
        if (error?.status === 409 && extra) {
          const candidatos = this.candidatosExtra(extra.clave, []);
          this.prepararSurtido({ clave: extra.clave, medicamento: extra.medicamento, lote: lote ?? null, candidatos }, candidatos[0]);
          return;
        }
        if (error?.status === 404) {
          this.filtroDesconocido.set('');
          this.codigoDesconocido.set({ codigo, lote });
          this.avisarCarrito('Esta caja todavía no está registrada. Elige abajo qué medicamento es; la próxima vez se reconoce sola.', 'warn');
          return;
        }
        this.avisarCarrito(mensajeDeError(error, 'No se pudo reconocer la caja.'), 'error');
        this.campoCodigo()?.nativeElement.focus();
      },
    });
  }

  /** HU42: liga el código nuevo al medicamento elegido y sigue como si la caja se hubiera reconocido. */
  asignarCodigo(clave: string): void {
    const desconocido = this.codigoDesconocido();
    if (!desconocido) return;
    this.api.escanear(this.area(), desconocido.codigo, desconocido.lote, clave).subscribe({
      next: (escaneo) => {
        this.codigoDesconocido.set(null);
        this.avisarCarrito(`Código guardado como ${escaneo.medicamento}.`, 'info');
        this.prepararSurtido(escaneo, escaneo.candidatos[0]);
      },
      error: (error) => this.avisarCarrito(mensajeDeError(error, 'No se pudo guardar el código.'), 'error'),
    });
  }

  /** Ingreso, egreso o cambio de cama: quien aparece es quien lo registró, no un médico. */
  esMovimientoCama(tipo: string): boolean {
    return tipo === 'INGRESO' || tipo === 'EGRESO' || tipo === 'CAMBIO_CAMA';
  }

  codigoDesdeCamara(codigo: string): void {
    this.camaraAbierta.set(false);
    this.codigoEscaneado = codigo;
    this.escanear();
  }

  /** Renglones agregados del historial con esa clave, como candidatos (cada uno con su fecha). */
  private candidatosExtra(clave: string, yaEstan: CandidatoCarrito[]): Candidato[] {
    const camas = this.carrito()?.camas ?? [];
    return [...this.extras()].flatMap(([idIngreso, lista]) => {
      const cama = camas.find((c) => c.idIngreso === idIngreso);
      return lista.filter((e) => e.clave === clave && cama && !yaEstan.some((c) => c.idIngreso === idIngreso))
        .map((e) => this.candidatoDeExtra(cama!, e));
    });
  }

  private candidatoDeExtra(cama: CamaCarrito, e: RenglonExtra): Candidato {
    return { idIngreso: cama.idIngreso, espacio: cama.espacio, paciente: cama.paciente, sugeridas: 0, entregadas: 0,
      historial: true, fecha: e.fecha, llaveExtra: e.llave };
  }

  // El backend dice "La caja es de <clave> …" cuando nadie la tiene pendiente hoy.
  private extraDelMensaje(mensaje: string): RenglonExtra | undefined {
    return [...this.extras().values()].flat().find((e) => mensaje.includes(e.clave));
  }

  // Sin código de barras: se surte desde el renglón del paciente (lote por FEFO).
  // "Elegir clave" (llega sin clave del catálogo) o "Cambiar clave" (el médico escribió una que no es): solo para este
  // paciente o para todos, con motivo.
  readonly clavePara = signal<{ cama: Pick<CamaCarrito, 'idIngreso' | 'espacio'>; linea: Pick<LineaCarrito, 'claveIndicada' | 'medicamento'> } | null>(null);
  /** Historial: la misma ventana de "Cambiar clave", para una indicación de cualquier día (o de un paciente que ya salió). */
  cambiarClaveHistorial(idIngreso: number, h: { espacio: string }, i: IndicacionEstancia): void {
    this.clavePara.set({ cama: { idIngreso, espacio: h.espacio }, linea: { claveIndicada: i.claveIndicada ?? i.clave, medicamento: i.medicamento } });
  }
  /** La ventana queda arriba de la lista: se lleva la vista hasta ella para que se vea qué se está cambiando. */
  abrirCambioClave(cama: CamaCarrito, linea: LineaCarrito): void {
    this.clavePara.set({ cama, linea });
  }

  claveCambiada(linea: Pick<LineaCarrito, 'medicamento'>, c: ClaveCambiada): void {
    const idIngreso = this.clavePara()?.cama.idIngreso;
    const original = this.clavePara()?.linea.claveIndicada;
    this.clavePara.set(null);
    // Lo que ya se metió desde el Historial guarda su clave en la pantalla: se cambia también (si no, seguía la del médico).
    if (original) {
      this.extras.update((m) => {
        const n = new Map<number, RenglonExtra[]>();
        m.forEach((lista, id) => n.set(id, !c.paraTodos && id !== idIngreso ? lista : lista.map((e) => (e.claveIndicada ?? e.clave) === original
          ? { ...e, clave: c.clave, claveIndicada: c.clave === original ? undefined : original } : e)));
        return n;
      });
    }
    // Si se cambió desde el Historial, se recarga con la clave nueva (y se sueltan las marcas de la clave de antes).
    if (idIngreso != null && this.modal()?.tipo === 'HISTORIAL') {
      this.egresadoElegidos.set(new Map());
      this.cargarHistorial(idIngreso);
    }
    this.avisarCarrito(`${linea.medicamento}: se surte con ${c.clave} (${c.nombre}) ${c.paraTodos ? 'para todos los pacientes, solo hoy' : 'solo para este paciente'}.`, 'info');
    this.cargarCarrito();
  }

  // Aviso "¿Será la .01?": la clave pendiente no tiene existencia (o no está en el catálogo) y una hermana sí.
  readonly sugerenciasClave = signal<Record<string, ClaveHermana>>({});
  private buscarSugerenciasClave(lineas: LineaCarrito[]): void {
    const claves = [...new Set(lineas.filter((l) => l.estado === 'PENDIENTE').map((l) => l.clave ?? l.claveIndicada).filter((c): c is string => !!c))];
    if (!claves.length || !this.puedeSurtir) return this.sugerenciasClave.set({});
    this.farmaciaApi.sugerenciasClave(claves).subscribe({ next: (s) => this.sugerenciasClave.set(s), error: () => this.sugerenciasClave.set({}) });
  }
  sugerenciaDe(l: LineaCarrito): ClaveHermana | undefined {
    const clave = l.clave ?? l.claveIndicada;
    return l.estado === 'PENDIENTE' && clave ? this.sugerenciasClave()[clave] : undefined;
  }

  // Aditivo de una solución sin escanear: se busca la clave (ej. "0524" potasio) y se surte para esa cama y solución.
  // Una solución puede llevar varios aditivos (o varias piezas de uno): tras meter uno, se vuelve a abrir para agregar otro
  // hasta "Listo". agregados: lo ya metido en esta vuelta, para que se vea.
  // fecha: aditivo desde el Historial, para la solución de un día anterior (o de un paciente que ya salió).
  readonly aditivoPara = signal<{ cama: Pick<CamaCarrito, 'idIngreso' | 'espacio' | 'paciente'>; linea: Pick<LineaCarrito, 'clave' | 'medicamento'>;
    agregados?: string[]; fecha?: string } | null>(null);
  private aditivoAbierto: { cama: Pick<CamaCarrito, 'idIngreso' | 'espacio' | 'paciente'>; linea: Pick<LineaCarrito, 'clave' | 'medicamento'>;
    agregados: string[]; fecha?: string } | null = null;

  /** Historial: aditivo para una solución indicada; se elige el día en que se dio (de inicio ayer, o el día elegido del egresado). */
  abrirAditivoHistorial(idIngreso: number, h: { espacio: string; paciente: string | null }, i: IndicacionEstancia): void {
    if (!i.clave) return;
    const ayer = new Date(`${this.hoyCarrito}T12:00:00`);
    ayer.setDate(ayer.getDate() - 1);
    const fecha = this.egresadoDia() || (this.camaDe(idIngreso) ? ayer.toLocaleDateString('en-CA') : this.hoyCarrito);
    this.aditivoAbierto = { cama: { idIngreso, espacio: h.espacio, paciente: h.paciente }, linea: { clave: i.clave, medicamento: i.medicamento },
      agregados: [], fecha };
    this.aditivoPara.set(this.aditivoAbierto);
  }
  fechaAditivo(fecha: string): void {
    if (!this.aditivoAbierto || !fecha) return;
    this.aditivoAbierto.fecha = fecha;
    this.aditivoPara.set({ ...this.aditivoAbierto });
  }
  abrirAditivo(cama: CamaCarrito, linea: LineaCarrito): void {
    this.aditivoAbierto = { cama, linea, agregados: [] };
    this.aditivoPara.set(this.aditivoAbierto);
  }
  cerrarAditivo(): void {
    this.aditivoAbierto = null;
    this.aditivoPara.set(null);
  }
  elegirAditivo(m: Medicamento): void {
    const a = this.aditivoPara();
    if (!a) return;
    this.aditivoPara.set(null);
    // Paciente que ya salió: el aditivo entra a la lista y se guarda con "Registrar", junto con la solución (una sola hoja).
    if (a.fecha && !this.camaDe(a.cama.idIngreso) && a.linea.clave) {
      const i: IndicacionEstancia = { indicado: null, clave: m.clave, medicamento: `${m.nombreGenerico} (aditivo de ${a.linea.medicamento})`,
        posologia: null, activo: true, suspendido: null, folio: null, piezasSurtidas: 0, surtidos: [] };
      this.egresadoElegidos.update((mapa) => new Map(mapa).set(`aditivo|${a.linea.clave}|${m.clave}`, { i, piezas: null, aditivoDe: a.linea.clave! }));
      this.egresadoDia.set(a.fecha);
      this.aditivoAbierto = null;
      return;
    }
    const candidato: Candidato = { idIngreso: a.cama.idIngreso, espacio: a.cama.espacio, paciente: a.cama.paciente, sugeridas: 0, entregadas: 0,
      aditivoDe: a.linea.clave, aditivoNombre: a.linea.medicamento, fecha: a.fecha };
    this.prepararSurtido({ clave: m.clave, medicamento: m.nombreGenerico, lote: null, candidatos: [candidato] }, candidato);
  }

  // Aditivo: se vuelve a ofrecer otro para la misma solución (hasta "Listo").
  private otroAditivo(candidato: Candidato, piezas: number, medicamento: string): void {
    const ad = this.aditivoAbierto;
    if (candidato.aditivoDe && ad && ad.linea.clave === candidato.aditivoDe && ad.cama.idIngreso === candidato.idIngreso) {
      ad.agregados = [...ad.agregados, `${piezas} pz de ${medicamento}`];
      this.aditivoPara.set({ ...ad });
    }
  }

  surtirRenglon(cama: CamaCarrito, linea: LineaCarrito): void {
    if (!linea.clave) return;
    const candidato: Candidato = {
      idIngreso: cama.idIngreso,
      espacio: cama.espacio,
      paciente: cama.paciente,
      sugeridas: linea.piezasDia ?? linea.dosis24h ?? 0,
      entregadas: linea.entregadas,
    };
    this.prepararSurtido({ clave: linea.clave, medicamento: linea.medicamento ?? linea.clave, lote: this.loteDe(cama.idIngreso, linea.clave) || null,
      candidatos: [candidato] }, candidato);
  }

  /** S.S.E. de un renglón agregado del historial: con su fecha y el lote del renglón. */
  surtirExtra(cama: CamaCarrito, e: RenglonExtra): void {
    const candidato = this.candidatoDeExtra(cama, e);
    this.prepararSurtido({ clave: e.clave, medicamento: e.medicamento, lote: this.loteDe(cama.idIngreso, e.clave) || null, candidatos: [candidato] }, candidato);
  }

  // ---------- Historial e indicaciones del día (ventana) ----------

  abrirModal(idIngreso: number, tipo: 'HISTORIAL' | 'DIA'): void {
    this.modal.set({ idIngreso, tipo });
    if (!this.historiales().has(idIngreso)) this.cargarHistorial(idIngreso);
  }

  camaDe(idIngreso: number): CamaCarrito | undefined {
    return this.carrito()?.camas.find((c) => c.idIngreso === idIngreso);
  }

  /** Todas las indicaciones de la estancia, por el día en que se indicaron (lo más nuevo arriba). */
  porDia(h: HistorialCama): { dia: string; lista: IndicacionEstancia[] }[] {
    const dias = new Map<string, IndicacionEstancia[]>();
    for (const i of h.indicaciones) {
      const dia = i.indicado ? i.indicado.slice(0, 10) : '';
      dias.set(dia, [...(dias.get(dia) ?? []), i]);
    }
    return [...dias].map(([dia, lista]) => ({ dia, lista }));
  }

  /** Las del día: lo activo, la indicación más reciente de cada medicamento (lo que sale en la hoja de hoy). */
  delDia(h: HistorialCama): IndicacionEstancia[] {
    const vistas = new Set<string>();
    return h.indicaciones.filter((i) => i.activo && !vistas.has(i.clave ?? i.medicamento) && !!vistas.add(i.clave ?? i.medicamento));
  }

  /** 🕘: medicamentos que quedaron sin surtir en días anteriores y que no están ya en la tarjeta. */
  pendientesPrevios(idIngreso: number): number {
    const h = this.historiales().get(idIngreso);
    if (!h) return 0;
    const enTarjeta = new Set([...(this.camaDe(idIngreso)?.lineas ?? []).map((l) => l.clave), ...(this.extras().get(idIngreso) ?? []).map((e) => e.clave)]);
    const claves = new Set<string>();
    for (const d of h.dias) {
      if (d.dia === this.carrito()?.dia) continue;
      for (const l of d.lineas) if (l.clave && this.surtibleDesdeHistorial(d, l) && !enTarjeta.has(l.clave)) claves.add(l.clave);
    }
    return claves.size;
  }

  /** Lo que el historial dice que quedó sin surtir de esa clave (para marcarlo en la ventana). */
  sinSurtir(h: HistorialCama, clave: string | null): boolean {
    return !!clave && h.dias.some((d) => d.dia !== this.carrito()?.dia && d.lineas.some((l) => l.clave === clave && this.surtibleDesdeHistorial(d, l)));
  }

  yaEnTarjeta(idIngreso: number, i: IndicacionEstancia): boolean {
    return !!this.extras().get(idIngreso)?.some((e) => e.llave === llaveIndicacion(i.clave, i.medicamento, i.folio));
  }

  /** "Surtir" en la ventana: entra como renglón en la tarjeta del paciente; se descuenta hasta escanear o dar S.S.E. */
  agregarATarjeta(idIngreso: number, i: IndicacionEstancia): void {
    const cama = this.camaDe(idIngreso);
    const h = this.historiales().get(idIngreso);
    if (!i.clave || !cama || !h) return;
    const hoy = this.hoyCarrito;
    // Entra al carrito de hoy; si en verdad se dio otro día, se cambia la fecha del renglón.
    const r = this.rangoDiaAnterior(i);
    const pendienteHoy = cama.lineas.find((l) => l.clave === i.clave && l.estado === 'PENDIENTE');
    // Si en el paso 1 se eligieron otros pacientes, este entra también; si no, su tarjeta no se vería en el carrito.
    if (this.elegidosImprimir().size) this.elegidosImprimir.update((s) => new Set(s).add(idIngreso));
    if (pendienteHoy) {
      this.avisarCarrito(`${i.medicamento} ya está pendiente en la tarjeta de la cama ${cama.espacio}. Da "🛒 Ir a su tarjeta del carrito" para surtirlo.`, 'info');
      return;
    }
    const extra: RenglonExtra = { llave: llaveIndicacion(i.clave, i.medicamento, i.folio), clave: i.clave, medicamento: i.medicamento,
      posologia: i.posologia, indicado: i.indicado, fecha: hoy, min: r.min > hoy ? hoy : r.min, max: hoy };
    this.extras.update((m) => new Map(m).set(idIngreso, [...(m.get(idIngreso) ?? []).filter((e) => e.llave !== extra.llave), extra]));
    this.avisarCarrito(`${i.medicamento} se agregó a la tarjeta de la cama ${cama.espacio}. Da "🛒 Ir a su tarjeta del carrito" y escanéalo o usa S.S.E.`, 'info');
  }

  /** Cierra la ventana y lleva al carrito con la tarjeta de ese paciente hasta arriba. */
  verSuTarjeta(idIngreso: number): void {
    this.modal.set(null);
    this.pacienteArriba.set(idIngreso);
    if (this.elegidosImprimir().size) this.elegidosImprimir.update((s) => new Set(s).add(idIngreso));
    if (this.vista() === 'CARRITO') window.scrollTo({ top: 0, behavior: 'smooth' });
    else this.cambiarVista('CARRITO');
  }

  // Paciente que ya salió: varios medicamentos a la vez (llave de la indicación → piezas) y el día en que los consumió.
  // aditivoDe: aditivo de una solución (se registra junto con lo demás, en la misma hoja).
  readonly egresadoElegidos = signal<Map<string, { i: IndicacionEstancia; piezas: number | null; aditivoDe?: string }>>(new Map());
  readonly egresadoDia = signal('');
  readonly registrandoEgresado = signal(false);

  llave(i: IndicacionEstancia): string {
    return llaveIndicacion(i.clave, i.medicamento, i.folio);
  }

  egresadoMarcado(i: IndicacionEstancia): boolean {
    return this.egresadoElegidos().has(llaveIndicacion(i.clave, i.medicamento, i.folio));
  }

  alternarEgresado(i: IndicacionEstancia): void {
    const llave = llaveIndicacion(i.clave, i.medicamento, i.folio);
    const m = new Map(this.egresadoElegidos());
    if (!m.delete(llave)) m.set(llave, { i, piezas: null });
    this.egresadoElegidos.set(m);
    if (!this.egresadoDia()) this.egresadoDia.set(this.rangoDiaAnterior(i, true).propuesto);
  }

  /** Aditivos ya en la lista (paciente que ya salió): se ven abajo, con sus piezas. */
  aditivosEgresado(): { llave: string; i: IndicacionEstancia; piezas: number | null }[] {
    return [...this.egresadoElegidos()].filter(([, v]) => v.aditivoDe).map(([llave, v]) => ({ llave, i: v.i, piezas: v.piezas }));
  }
  piezasAditivo(llave: string, valor: number | string | null): void {
    const n = Number(valor);
    this.egresadoElegidos.update((m) => { const v = m.get(llave); return v ? new Map(m).set(llave, { ...v, piezas: Number.isFinite(n) && n > 0 ? Math.floor(n) : null }) : m; });
  }
  quitarAditivo(llave: string): void {
    this.egresadoElegidos.update((m) => { const c = new Map(m); c.delete(llave); return c; });
  }

  piezasEgresado(i: IndicacionEstancia, valor: number | string | null): void {
    const llave = llaveIndicacion(i.clave, i.medicamento, i.folio);
    const m = new Map(this.egresadoElegidos());
    const n = Number(valor);
    m.set(llave, { i, piezas: Number.isFinite(n) && n > 0 ? Math.floor(n) : null });
    this.egresadoElegidos.set(m);
  }

  /** Por qué todavía no se puede registrar (vacío = listo). */
  faltaEgresado(): string {
    const lista = [...this.egresadoElegidos().values()];
    if (!lista.length) return 'Marca los medicamentos que consumió.';
    if (!this.egresadoDia()) return 'Elige el día en que los consumió.';
    const sinPiezas = lista.filter((e) => !e.piezas).map((e) => e.i.medicamento);
    if (sinPiezas.length) return `Escribe las piezas de: ${sinPiezas.join(', ')}.`;
    return '';
  }

  /** Registra todos los marcados en la hoja de ese día (una sola hoja: comparten el cierre) y la abre para imprimir. */
  registrarEgresado(idIngreso: number): void {
    const lista = [...this.egresadoElegidos().values()];
    const dia = this.egresadoDia();
    if (this.faltaEgresado() || this.registrandoEgresado()) return;
    const pestana = pestanaParaImprimir();
    this.registrandoEgresado.set(true);
    const hechos: string[] = [];
    const siguiente = (n: number, cierre?: string, ultimo?: SurtidoDiaAnterior): void => {
      if (n >= lista.length) {
        this.registrandoEgresado.set(false);
        this.egresadoElegidos.set(new Map());
        this.cargarHistorial(idIngreso);
        if (ultimo) this.listoDiaAnterior(ultimo, hechos.join(', '), pestana);
        return;
      }
      const e = lista[n];
      this.api.surtirDiaAnterior(idIngreso, dia, e.i.clave!, e.piezas!, undefined, cierre, e.aditivoDe).subscribe({
        next: (r) => {
          hechos.push(`${e.piezas} pzs de ${e.i.medicamento}`);
          siguiente(n + 1, r.cierre, r);
        },
        error: (error) => {
          this.registrandoEgresado.set(false);
          this.cargarHistorial(idIngreso);
          // Lo ya guardado se queda; se avisa cuál falló para que no se repita lo anterior.
          const guardados = new Set(lista.slice(0, n));
          this.egresadoElegidos.update((m) => new Map([...m].filter(([, v]) => !guardados.has(v))));
          if (ultimo) this.listoDiaAnterior(ultimo, hechos.join(', '), pestana);
          else pestana?.close();
          this.avisarCarrito(`${hechos.length ? 'Se guardó: ' + hechos.join(', ') + '. ' : ''}No se pudo ${e.i.medicamento}: `
            + mensajeDeError(error, 'error al registrar.'), 'error');
        },
      });
    };
    siguiente(0);
  }

  // Pacientes que ya salieron de la cama (últimos 15 días): su historial, para ver o registrar lo que consumieron.
  verAnterior(idIngreso: number): void {
    this.egresadoElegidos.set(new Map());
    this.egresadoDia.set('');
    this.historiales.update((m) => { const n = new Map(m); n.delete(idIngreso); return n; });
    this.abrirModal(idIngreso, 'HISTORIAL');
  }

  verTodosEnCarrito(): void {
    this.elegidosImprimir.set(new Set());
    this.pacienteArriba.set(null);
  }

  quitarExtra(idIngreso: number, llave: string): void {
    this.extras.update((m) => {
      const lista = (m.get(idIngreso) ?? []).filter((e) => e.llave !== llave);
      const nuevo = new Map(m);
      if (lista.length) nuevo.set(idIngreso, lista);
      else nuevo.delete(idIngreso);
      return nuevo;
    });
  }

  fechaExtra(idIngreso: number, e: RenglonExtra, fecha: string): void {
    if (!fecha) return;
    const dia = fecha < e.min ? e.min : fecha > this.hoyCarrito ? this.hoyCarrito : fecha;
    this.extras.update((m) => new Map(m).set(idIngreso, (m.get(idIngreso) ?? []).map((x) => (x.llave === e.llave ? { ...x, fecha: dia } : x))));
  }

  /**
   * Días que se pueden elegir: del 1 de enero a ayer (o hoy si ya salió). No se limita a cuando estuvo indicado:
   * Farmacia lo eligió del Historial y sabe que se dio. El día que se propone es el de su cancelación, si fue antes.
   */
  // hastaHoy: paciente que ya salió (no tiene carrito de hoy), así que también se le registra lo de hoy.
  rangoDiaAnterior(i: IndicacionEstancia, hastaHoy = false): { min: string; max: string; propuesto: string } {
    const hoy = this.hoyIsoLocal();
    const ayer = new Date(`${hoy}T12:00:00`);
    if (!hastaHoy) ayer.setDate(ayer.getDate() - 1);
    const ayerIso = ayer.toLocaleDateString('en-CA');
    const propuesto = i.suspendido && i.suspendido.slice(0, 10) < ayerIso ? i.suspendido.slice(0, 10) : ayerIso;
    return { min: `${hoy.slice(0, 4)}-01-01`, max: ayerIso, propuesto };
  }

  private hoyIsoLocal(): string {
    return new Date().toLocaleDateString('en-CA');
  }

  /** Lo surtido con fecha anterior se junta en la sesión de ese día (una hoja por paciente al imprimir). */
  private anotarSesion(r: SurtidoDiaAnterior): void {
    const previa = this.sesionDiaAnterior();
    const misma = previa?.cierre === r.cierre;
    const ingresos = misma ? previa!.ingresos : [];
    this.sesionDiaAnterior.set({ dia: r.dia, cierre: r.cierre, central: r.central, surtidos: (misma ? previa!.surtidos : 0) + 1,
      ingresos: ingresos.includes(r.ingreso) ? ingresos : [...ingresos, r.ingreso] });
  }

  /** Aviso e impresión de la hoja de un surtido guardado en otro día. */
  private listoDiaAnterior(r: SurtidoDiaAnterior, que: string, pestana: Window | null): void {
    this.avisarCarrito(`Guardado con fecha del ${this.diaLargo(r.dia)}: ${que}. Toma el folio que le toca por su fecha (los de ese turno se recorren) y va en la baja por volumen `
      + `${r.bajaVolumen} de ese día: si ya la capturaste en Intelisis, captura aparte solo esta hoja.`, 'info');
    abrirHojaBaja({ id: 0, central: r.central, diaHoja: r.dia, ingreso: r.ingreso, cierre: r.cierre }, pestana);
  }

  // Fecha del carrito: de inicio hoy. Con un día anterior, TODO lo que se surta se guarda en ese día (no en el
  // carrito de hoy) hasta que se regrese a hoy; lo de esa sesión comparte cierre: una hoja por paciente, no una por medicamento.
  readonly hoyCarrito = this.hoyIsoLocal();
  readonly eneroCarrito = `${this.hoyCarrito.slice(0, 4)}-01-01`;
  readonly fechaSurtido = signal(this.hoyCarrito);
  readonly sesionDiaAnterior = signal<{ dia: string; cierre: string; central: string; ingresos: number[]; surtidos: number } | null>(null);
  // "Cambiar fecha" de lo ya metido al carrito abierto: cama, clave ('*' = todo lo de la cama) y el día en que de verdad se surtió.
  readonly fechaLinea = signal<{ idIngreso: number; clave: string; dia: string } | null>(null);

  tieneSurtido(cama: CamaCarrito): boolean {
    return cama.lineas.some((l) => l.clave && l.entregadas > 0);
  }

  cambiarFechaCarrito(dia: string): void {
    this.fechaSurtido.set(dia && dia <= this.hoyCarrito ? dia : this.hoyCarrito);
    this.cargarLotes();
    // Otra fecha, otra sesión (lo ya guardado se reimprime desde Hojas de baja).
    this.sesionDiaAnterior.set(null);
  }

  imprimirSesionDiaAnterior(): void {
    const s = this.sesionDiaAnterior();
    if (!s) return;
    this.abrirBajas({ dia: s.dia, ingresos: s.ingresos, cierre: s.cierre });
  }

  /** Lo de la cama que está en el carrito abierto (una clave o todas) pasa al día en que de verdad se surtió. */
  pasarADia(cama: CamaCarrito): void {
    const f = this.fechaLinea();
    if (!f?.dia || f.dia >= this.hoyCarrito || this.surtiendo()) return;
    const lineas = cama.lineas.filter((l) => l.clave && l.entregadas > 0 && (f.clave === '*' || l.clave === f.clave));
    if (!lineas.length) return;
    const pestana = pestanaParaImprimir();
    this.surtiendo.set(true);
    this.api.pasarADiaAnterior(cama.idIngreso, lineas.map((l) => l.clave!), f.dia).subscribe({
      next: (r) => {
        this.surtiendo.set(false);
        this.fechaLinea.set(null);
        const que = lineas.length === 1 ? `${lineas[0].entregadas} pzs de ${lineas[0].medicamento}` : `${lineas.length} medicamentos`;
        this.listoDiaAnterior(r, `${que} (cama ${cama.espacio}); salió del carrito de hoy`, pestana);
        this.cargarCarrito();
      },
      error: (error) => {
        pestana?.close();
        this.surtiendo.set(false);
        this.avisarCarrito(mensajeDeError(error, 'No se pudo cambiar la fecha.'), 'error');
      },
    });
  }

  /** Se puede surtir: está pendiente (hoy o un día anterior), en el catálogo y no se surtió después. */
  surtibleDesdeHistorial(dia: HistorialCama['dias'][number], l: LineaCarrito): boolean {
    return l.estado === 'PENDIENTE' && l.enCatalogo && !!l.clave && !dia.surtidasDespues.includes(l.clave);
  }

  // "martes 18/11" (al mediodía para que la zona horaria no cambie el día).
  diaLargo(dia: string): string {
    const fecha = new Date(`${dia}T12:00:00`);
    return `${fecha.toLocaleDateString('es-MX', { weekday: 'long' })} ${fecha.toLocaleDateString('es-MX', { day: '2-digit', month: '2-digit' })}`;
  }

  private prepararSurtido(escaneo: EscaneoCarrito, candidato: Candidato): void {
    this.porSurtir.set(escaneo);
    // Si varios pacientes lo tienen pendiente, no se marca ninguno: el despachador toca la cama (evita surtir al que no es).
    if (escaneo.candidatos.length > 1) {
      this.candidato.set(null);
      this.piezas.set(null);
    } else {
      this.elegirCandidato(candidato);
    }
    this.mensajeCarrito.set('');
  }

  elegirCandidato(candidato: Candidato): void {
    this.candidato.set(candidato);
    this.previasCarrito.set([]);
    const expediente = this.carrito()?.camas.find((c) => c.idIngreso === candidato.idIngreso)?.expediente;
    const clave = this.porSurtir()?.clave;
    if (expediente && clave) {
      this.farmaciaApi.entregasPrevias(expediente, [clave]).subscribe({
        next: (previas) => this.previasCarrito.set(previas.filter((p) => p.area !== 'Hospitalización')),
      });
    }
    // Sugerencia: lo que falta del día, hasta una caja completa. Si la indicación no permite calcularlo
    // (por ejemplo "Unidosis" sin frecuencia), el campo queda vacío para que el despachador anote lo que entrega.
    const porCaja = this.catalogo.piezasPorCaja(this.porSurtir()?.clave);
    const falta = candidato.sugeridas - candidato.entregadas;
    this.piezas.set(candidato.sugeridas > 0 && falta > 0 ? Math.min(porCaja, falta) : null);
    setTimeout(() => (document.getElementById('piezas-carrito') as HTMLInputElement | null)?.focus());
  }

  cancelarSurtido(): void {
    this.porSurtir.set(null);
    this.candidato.set(null);
    this.campoCodigo()?.nativeElement.focus();
  }

  /** Piezas de más contra lo que pide la indicación del día (0 si no se puede calcular o no se pasa). */
  deMas(candidato: CandidatoCarrito | null, piezas: number | null): number {
    if (!candidato || !piezas || !candidato.sugeridas) return 0;
    return Math.max(0, candidato.entregadas + piezas - candidato.sugeridas);
  }

  confirmarSurtido(): void {
    const escaneo = this.porSurtir();
    const candidato = this.candidato();
    const piezas = this.piezas();
    if (!escaneo || !candidato || !piezas || piezas <= 0 || this.surtiendo()) return;
    // Renglón del historial: su propia fecha; lo demás, la fecha del carrito.
    const fecha = candidato.fecha ?? this.fechaSurtido();
    // La caja escaneada manda su lote; si no trae, el elegido en el renglón (o FEFO).
    const lote = escaneo.lote || this.loteDe(candidato.idIngreso, escaneo.clave) || undefined;
    const listo = (): void => {
      if (candidato.llaveExtra) {
        this.quitarExtra(candidato.idIngreso, candidato.llaveExtra);
        this.cargarHistorial(candidato.idIngreso);
      }
    };
    // Día anterior, o un paciente que ya salió (no tiene carrito de hoy): se guarda en la hoja de ese día.
    if (fecha < this.hoyCarrito || (!!candidato.fecha && !this.camaDe(candidato.idIngreso))) {
      const sesion = this.sesionDiaAnterior();
      this.surtiendo.set(true);
      this.api.surtirDiaAnterior(candidato.idIngreso, fecha, escaneo.clave, piezas, lote, sesion?.dia === fecha ? sesion.cierre : undefined,
        candidato.aditivoDe).subscribe({
        next: (r) => {
          this.surtiendo.set(false);
          this.anotarSesion(r);
          listo();
          this.porSurtir.set(null);
          this.candidato.set(null);
          this.otroAditivo(candidato, piezas, escaneo.medicamento);
          if (this.modal()?.idIngreso === candidato.idIngreso) this.cargarHistorial(candidato.idIngreso);
          this.avisarCarrito(`Guardado con fecha del ${this.diaLargo(r.dia)}: ${piezas} pzs de ${escaneo.medicamento} (cama ${candidato.espacio}). `
            + 'Al terminar, imprime las hojas de ese día con el botón "Imprimir hojas" de arriba.', 'info');
          this.cargarCarrito();
          this.campoCodigo()?.nativeElement.focus();
        },
        error: (error) => {
          this.surtiendo.set(false);
          this.avisarCarrito(mensajeDeError(error, 'No se pudo surtir con esa fecha.'), 'error');
        },
      });
      return;
    }
    this.surtiendo.set(true);
    this.api.surtir(candidato.idIngreso, escaneo.clave, piezas, lote, !!candidato.historial, candidato.aditivoDe).subscribe({
      next: (surtido) => {
        this.surtiendo.set(false);
        listo();
        const lotes = surtido.partidas.map((p) => `${p.lote} (${p.entregada})`).join(', ');
        this.avisarCarrito(`Surtido a cama ${candidato.espacio}: ${piezas} pzs de ${escaneo.medicamento}. Lote ${lotes}.`, 'info');
        this.porSurtir.set(null);
        this.candidato.set(null);
        this.otroAditivo(candidato, piezas, escaneo.medicamento);
        this.cargarCarrito();
        this.campoCodigo()?.nativeElement.focus();
      },
      error: (error) => {
        this.surtiendo.set(false);
        this.avisarCarrito(mensajeDeError(error, 'No se pudo surtir.'), 'error');
      },
    });
  }

  // Lo surtido que regresa (el paciente se fue, no se aplicó): se registra en Devoluciones con su receta del día.
  devolver(idIngreso: number): void {
    this.router.navigate(['/farmacia/dispensacion/devoluciones'], {
      queryParams: { buscar: `HOSP-${this.diaSurtidos().replaceAll('-', '')}-${idIngreso}` },
    });
  }

  // Saca del carrito lo que se metió (por ejemplo, porque el médico lo canceló): regresa al inventario.
  sacarDelCarrito(cama: CamaCarrito, linea: LineaCarrito): void {
    if (!linea.clave) return;
    // Sacar regresa al inventario lo ya surtido: para una segunda tanda se usa "Surtir más" (caso del 30/11).
    if (linea.estado !== 'SUSPENDIDO' && !confirm(`¿Sacar ${linea.entregadas} pzs de ${linea.medicamento} (cama ${cama.espacio})? `
      + 'Regresan al inventario como si no se hubieran entregado. Si es otra tanda, usa "Surtir más".')) return;
    this.api.quitar(cama.idIngreso, linea.clave, linea.estado === 'SUSPENDIDO' ? 'Cancelado por el médico' : 'Se sacó del carrito').subscribe({
      next: (carrito) => {
        this.carrito.set(carrito);
        this.avisarCarrito(`Se sacó del carrito ${linea.medicamento} (cama ${cama.espacio}); regresó al inventario.`, 'info');
      },
      error: (error) => this.avisarCarrito(mensajeDeError(error, 'No se pudo sacar del carrito.'), 'error'),
    });
  }

  /** Cantidad cambiada en el panel 🛒: más = otra tanda; menos = se saca y se vuelve a meter con lo correcto. */
  cambiarCantidad(cama: CamaCarrito, linea: LineaCarrito, valor: number | string | null): void {
    const nueva = Number(valor);
    if (!linea.clave || !Number.isInteger(nueva) || nueva < 1 || nueva === linea.entregadas || this.surtiendo()) return;
    const clave = linea.clave;
    // Un solo lote: se regresa al mismo; con varios, SICOMED vuelve a tomar por FEFO.
    const lote = linea.lotes && !linea.lotes.includes(',') ? linea.lotes : undefined;
    const fallo = (error: unknown): void => {
      this.surtiendo.set(false);
      this.cargarCarrito();
      this.avisarCarrito(mensajeDeError(error, 'No se pudo cambiar la cantidad.'), 'error');
    };
    const listo = (): void => {
      this.surtiendo.set(false);
      this.cargarCarrito();
      this.avisarCarrito(`${linea.medicamento} (cama ${cama.espacio}): ahora ${nueva} pzs en el carrito.`, 'info');
    };
    this.surtiendo.set(true);
    if (nueva > linea.entregadas) {
      this.api.surtir(cama.idIngreso, clave, nueva - linea.entregadas, lote, true).subscribe({ next: listo, error: fallo });
      return;
    }
    this.api.quitar(cama.idIngreso, clave, `Cantidad corregida a ${nueva} pzs`).subscribe({
      next: () => this.api.surtir(cama.idIngreso, clave, nueva, lote, true).subscribe({ next: listo, error: fallo }),
      error: fallo,
    });
  }

  // Finaliza el despacho (del día o de urgencia): si quedó algo cancelado o de un egresado, pregunta
  // si ya se aplicó; luego imprime la baja por volumen que se captura en Intelisis.
  terminarCarrito(confirmarCancelados = false, pestana: Window | null = pestanaParaImprimir()): void {
    if (this.terminando()) return;
    this.terminando.set(true);
    // Las hojas de los pacientes surtidos en ESTE carrito (no las de un carrito anterior del día).
    const ingresos = (this.carrito()?.camas ?? []).filter((c) => c.lineas.some((l) => l.entregadas > 0)).map((c) => c.idIngreso);
    // Si el carrito del día ya se había terminado, esto es una urgencia: se suma a la misma baja.
    const urgencia = !!this.carrito()?.cerradoEn;
    this.api.terminar(this.area(), confirmarCancelados).subscribe({
      next: (bajas) => {
        this.terminando.set(false);
        this.cargarCarrito();
        this.resumenAbierto.set(false);
        if (!bajas.length) {
          pestana?.close();
          this.avisarCarrito('Carrito terminado. No hubo surtidos nuevos, así que no hay nada que sumar a la baja.', 'warn');
          return;
        }
        const baja = bajas[0];
        this.avisarCarrito(urgencia
          ? `Urgencia sumada a la baja del día ${baja.observaciones}: ahora ${baja.totalPiezas} pzs. Si ya la capturaste en Intelisis, agrega solo lo surtido de urgencia.`
          : `Carrito terminado: baja por volumen ${baja.observaciones} (${baja.totalPiezas} pzs). Captúrala en Intelisis con ese folio en Observaciones.`, 'info');
        // Sale la hoja de cada paciente; la baja por volumen se reimprime en "Surtidos del día".
        // Solo lo de ESTE carrito (la hoja del paciente junta todo el día; una urgencia no repite lo de la mañana).
        this.abrirBajas({ ingresos, cierre: baja.fecha }, pestana);
      },
      error: (error) => {
        this.terminando.set(false);
        if (error?.status === 409 && !confirmarCancelados) {
          // La pregunta va en la misma pantalla (la del navegador se quedaba escondida detrás de la pestaña en blanco).
          pestana?.close();
          void this.notificaciones.confirmar({
            titulo: 'Hay medicamentos por decidir',
            mensaje: mensajeDeError(error, 'Hay medicamentos por decidir en el carrito.')
              + ' Lo que no saques del carrito cuenta como YA APLICADO y se queda en la baja.',
            textoAceptar: 'Finalizar así',
            textoCancelar: 'Revisar primero',
          }).then((ok) => { if (ok) this.terminarCarrito(true); });
          return;
        }
        pestana?.close();
        this.avisarCarrito(mensajeDeError(error, 'No se pudo terminar el carrito.'), 'error');
      },
    });
  }

  ahora(): string {
    return new Date().toLocaleString('es-MX', { dateStyle: 'long', timeStyle: 'short' });
  }

  // Para el botón "Abrir hoja de baja" del aviso (por si el navegador no abrió la pestaña sola).
  protected readonly ultimaHoja = ultimaHoja;
  abrirUltimaHoja(): void {
    const url = ultimaHoja();
    if (url) window.open(url, '_blank');
  }

  private avisarCarrito(texto: string, tipo: 'info' | 'error' | 'warn'): void {
    ultimaHoja.set(null);
    this.mensajeCarrito.set(texto);
    this.tipoMensajeCarrito.set(tipo);
  }

  // Buscador de pacientes en todas las áreas.
  readonly buscarTodas = signal('');
  readonly encontradas = signal<CamaHospitalizacion[] | null>(null);

  totalEncontrados(lista: CamaHospitalizacion[]): number {
    return lista.reduce((suma, c) => suma + c.pacientes.length, 0);
  }
  buscarEnTodas(): void {
    const texto = this.buscarTodas().trim();
    if (texto.length < 3) return this.encontradas.set(null);
    this.api.buscarCamas(texto).subscribe({
      next: (camas) => this.encontradas.set(camas),
      error: (error) => this.error.set(mensajeDeError(error, 'No se pudo buscar al paciente.')),
    });
  }
  /** Lleva a otra cama (puede ser de otra área): se pide su detalle para saber su área. */
  irAEspacio(espacio: string): void {
    this.api.detalle(espacio).subscribe({
      next: (d) => this.irACama(d.cama),
      error: (error) => this.error.set(mensajeDeError(error, 'No se pudo abrir la cama.')),
    });
  }
  irACama(cama: CamaHospitalizacion): void {
    this.encontradas.set(null);
    this.buscarTodas.set('');
    if (this.area() !== cama.central) this.elegirArea(cama.central);
    this.elegirCama(cama.espacio);
  }
  nombreDeArea(central: string): string {
    return this.areas().find((a) => a.central === central)?.nombre ?? central;
  }

  elegirArea(central: string): void {
    this.area.set(central);
    try {
      localStorage.setItem(AREA_STORAGE_KEY, central);
    } catch {
      // Sin almacenamiento solo se pierde recordar el área.
    }
    this.camaElegida.set(null);
    this.detalle.set(null);
    this.busqueda.set('');
    this.carrito.set(null);
    this.porSurtir.set(null);
    this.mensajeCarrito.set('');
    this.busquedaCarrito.set('');
    this.elegidosImprimir.set(new Set());
    this.pacienteArriba.set(null);
    this.historiales.set(new Map());
    this.seleccionImprimir.set(new Map());
    this.extras.set(new Map());
    this.loteElegido.set(new Map());
    this.modal.set(null);
    this.resumenAbierto.set(false);
    this.cargarArea(central);
  }

  private cargarArea(central: string): void {
    // El carrito también da el color de cada cama en el mapa (pendiente, surtido, cancelado por sacar).
    this.cargarCarrito();
    if (this.vista() === 'SURTIDOS') this.cargarSurtidos();
    this.api.camas(central).subscribe({
      next: (camas) => this.camas.set(camas),
      error: (error) => this.error.set(mensajeDeError(error, 'No se pudieron cargar las camas del área.')),
    });
    this.api.novedades(central).subscribe({ next: (lista) => this.novedades.set(lista) });
  }

  // Abre el detalle de la cama y apaga su aviso para este usuario.
  elegirCama(espacio: string): void {
    this.camaElegida.set(espacio);
    this.cargandoDetalle.set(true);
    this.api.detalle(espacio).subscribe({
      next: (detalle) => {
        this.cargandoDetalle.set(false);
        this.detalle.set(detalle);
        // En pantallas angostas el detalle queda debajo de las camas: se baja hasta él.
        if (window.innerWidth <= 1100) {
          setTimeout(() => document.querySelector('.lateral-hosp')?.scrollIntoView({ behavior: 'smooth', block: 'start' }));
        }
        if (detalle.cama.novedades > 0) {
          this.api.marcarVisto(espacio).subscribe({
            next: () => {
              this.camas.update((lista) => lista.map((c) => (c.espacio === espacio ? { ...c, novedades: 0 } : c)));
              this.novedades.update((lista) => lista.map((e) => (e.espacio === espacio ? { ...e, visto: true } : e)));
              this.areas.update((lista) =>
                lista.map((a) => (a.central === detalle.cama.central ? { ...a, conNovedades: Math.max(0, a.conNovedades - 1) } : a)),
              );
            },
          });
        }
      },
      error: (error) => {
        this.cargandoDetalle.set(false);
        this.error.set(mensajeDeError(error, 'No se pudo abrir la cama.'));
      },
    });
  }

  /** "Surtir" del mapa: siempre al paso 1 (lista de pacientes para elegir); desde una cama, ese paciente ya marcado y arriba. */
  irAlCarrito(idIngreso: number | null): void {
    this.pacienteArriba.set(idIngreso);
    if (idIngreso !== null) this.elegidosImprimir.set(new Set([idIngreso]));
    this.cambiarVista('INDICACIONES');
  }

  /** Color y texto de la cama en el mapa (el color nunca va solo: siempre lleva su texto). */
  estadoCama(cama: CamaHospitalizacion): { clase: string; texto: string } {
    if (cama.estado === 'LIBRE') return { clase: 'vacia', texto: 'Vacía' };
    const ingresos = new Set(cama.pacientes.map((p) => p.idIngreso));
    const carrito = this.carrito();
    const lineas = (carrito?.camas ?? []).filter((c) => ingresos.has(c.idIngreso)).flatMap((c) => c.lineas);
    const porSacar = lineas.filter((l) => l.estado === 'SUSPENDIDO').length;
    if (porSacar) return { clase: 'cancelado', texto: `✕ ${porSacar} por sacar` };
    if (cama.novedades) return { clase: 'nuevo', texto: `● ${cama.novedades} ${cama.novedades === 1 ? 'aviso nuevo' : 'avisos nuevos'}` };
    if (!carrito) return { clase: 'ocupada', texto: '' };
    const pendientes = lineas.filter((l) => l.estado === 'PENDIENTE' && l.enCatalogo).length;
    if (pendientes) return { clase: 'pendiente', texto: `◐ ${pendientes} ${pendientes === 1 ? 'pendiente' : 'pendientes'}` };
    return { clase: 'surtido', texto: lineas.some((l) => l.entregadas > 0) ? '✔ Surtido' : '✔ Sin pendientes' };
  }

  /** Panel de la cama: los cambios de indicaciones de hoy (nueva, cambio de dosis, cancelado). */
  indicacionesDeHoy(eventos: EventoHospitalizacion[]): EventoHospitalizacion[] {
    const hoy = new Date().toLocaleDateString('en-CA');
    return eventos.filter((e) => e.tipo.startsWith('MEDICAMENTO_') && new Date(e.fecha).toLocaleDateString('en-CA') === hoy);
  }

  cerrarDetalle(): void {
    this.camaElegida.set(null);
    this.detalle.set(null);
  }

  // ---------- Formato ----------

  primerPaciente(cama: CamaHospitalizacion) {
    return cama.pacientes[0] ?? null;
  }

  hora(valor: string | null): string {
    if (!valor) return '—';
    return new Date(valor).toLocaleString('es-MX', { day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit', hour12: false });
  }

  hace(valor: string | null): string {
    if (!valor) return 'sin lectura';
    const minutos = Math.round((Date.now() - new Date(valor).getTime()) / 60000);
    if (minutos < 1) return 'hace un momento';
    if (minutos < 60) return `hace ${minutos} min`;
    const horas = Math.round(minutos / 60);
    return `hace ${horas} h`;
  }

  dias(valor: number | null): string {
    if (valor === null) return '';
    return valor === 0 ? 'Ingresó hoy' : valor === 1 ? '1 día' : `${valor} días`;
  }
}

function leerAreaGuardada(): string | null {
  try {
    return localStorage.getItem(AREA_STORAGE_KEY);
  } catch {
    return null;
  }
}
