import { Component, ElementRef, computed, effect, inject, signal, untracked, viewChild } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { DatePipe } from '@angular/common';
import { ActivatedRoute } from '@angular/router';
import { ROL_ETIQUETA, Session } from '../../../auth/session';
import { Topbar } from '../../../shared/topbar/topbar';
import { Sidebar } from '../../../shared/sidebar/sidebar';
import { EscanerCamara } from '../../../shared/escaner-camara/escaner-camara';
import { leerGs1 } from '../../../shared/gs1';
import { HttpErrorResponse } from '@angular/common/http';
import { Medicamento, mensajeDeError } from '../../../almacen/almacen-api';
import { FARMACIA_MENU } from '../../farmacia-nav';
import { BuscadorMedicamento } from '../../buscador-medicamento/buscador-medicamento';
import {
  ClaveHermana, ClaveNoGuardada, EntregaPrevia, EntregaReciente, EntregaRequest, FarmaciaApi, Faltante, LoteFarmacia, POR_PERIODOS, Receta,
  RecetaIntelisis, detallePeriodos, esPorPeriodos, motivoPeriodos, recetaPorPeriodos,
} from '../../farmacia-api';
import { CambiarClave, ClaveCambiada } from '../../cambiar-clave/cambiar-clave';
import { recetaIdentica } from './receta-identica';
import { MarcaSeguridad } from '../../../shared/marca-seguridad/marca-seguridad';
import { SeguridadMedicamentos } from '../../../shared/seguridad-medicamentos';
import { CantidadPiezas } from '../../../shared/cantidad-piezas/cantidad-piezas';

/** Igual que el backend (ServicioEntregas.diceSinExistencia): "Sin existencia", "sin existencias", "No hay existencia"… */
function diceSinExistencia(motivo: string): boolean {
  const normal = motivo.normalize('NFD').replace(/\p{M}/gu, '').toLowerCase().replace(/\s+/g, ' ').trim();
  return normal.startsWith('sin existencia') || normal.startsWith('no hay existencia') || normal.startsWith('no hay en existencia');
}

// Receta repetida: misma clave en otro folio en los últimos seis meses (como el backend, DIAS_RECETA_REPETIDA_VENTANILLA).
const DIAS_RECETA_REPETIDA = 183;

// Clave indicada en la receta, con lo que se le va entregando (HU28, HU29).
interface ClaveReceta {
  clave: string;
  medicamento: string;
  piezasPorCaja: number | null;
  indicada: number;
  // HU29: si no hay existencia, la clave se marca como no dispensada con su motivo.
  noDispensada: boolean;
  motivo: string;
  // Veces anteriores que no se le entregó (al regresar con el mismo folio); no se borra.
  historial?: Faltante[];
  // La que escribió el médico en Intelisis (solo las que vienen de Intelisis); se puede "Cambiar clave".
  claveIndicada?: string | null;
  // Indicación del médico (Intelisis), piezas que alcanzan para 2 meses y, si se da más, por qué.
  indicacion?: string | null;
  piezasDosMeses?: number | null;
  justificacionDosMeses?: string;
  // Lo que pedía la receta antes de que el despachador lo corrigiera (Intelisis no dice si son cajas o piezas).
  indicadaReceta?: number;
  motivoCorreccion?: string;
  // Clave de la receta de Intelisis que no quedó guardada en una visita anterior y se agrega al surtir lo que falta.
  agregada?: boolean;
}

// Caja escaneada para la entrega (HU28, HU30).
interface CajaEscaneada {
  id: number;
  codigo: string;
  gtin: string;
  lote: string;
  caducidad: string;
  clave: string;
  piezas: number;
  // Clave a la que SICOMED tiene ligado el código escaneado (null = código desconocido o sin escanear).
  claveDelCodigo?: string | null;
}

type EstadoClave = 'COMPLETA' | 'PARCIAL' | 'NO_DISPENSADA' | 'SIN_ENTREGAR';

// Hay tres tipos de receta: unas traen nombre y expediente, otras la CURP y otras solo el
// nombre; por eso el paciente se busca de tres formas.
type ModoPaciente = 'EXPEDIENTE' | 'NOMBRE' | 'CURP' | 'FOLIO';

// Paciente leído de Intelisis (solo lectura); cada receta trae unos datos u otros.
interface Paciente {
  nombre: string;
  expediente: string | null;
  curp: string | null;
}

// Formato oficial de la CURP: 18 caracteres.
const PATRON_CURP = /^[A-Z][AEIOUX][A-Z]{2}\d{6}[HM][A-Z]{2}[B-DF-HJ-NP-TV-Z]{3}[0-9A-Z]\d$/;
// Letras mínimas para buscar por nombre.
const MINIMO_NOMBRE = 3;

// Farmacia · Ventanilla › Entrega con receta (HU28 a HU30).
// - El paciente se busca en Intelisis en solo lectura (por expediente, nombre o CURP).
// - Cada caja se escanea: con código GS1 se toma su lote; sin él, el backend asigna el lote
//   que sale primero (FEFO) y bloquea uno posterior o vencido (HU30).
// - Con ?receta=FOLIO se completa una receta parcial (HU29): se cargan sus claves pendientes.
// La clave de cada caja la elige el despachador entre las de la receta, porque el rol
// Farmacia no puede consultar los códigos de barras de Almacén.
import { abrirHojaBaja, pestanaParaImprimir } from '../../hojas-baja/abrir-hoja-baja';

const PERIODO_COMUN = 'TX 2 meses';

@Component({
  selector: 'app-nueva-entrega',
  imports: [CantidadPiezas, MarcaSeguridad, FormsModule, DatePipe, Topbar, Sidebar, EscanerCamara, BuscadorMedicamento, CambiarClave],
  templateUrl: './nueva-entrega.html',
  styleUrls: ['../../panel-farmacia/panel-farmacia.css', '../../farmacia-comun.css', './nueva-entrega.css'],
})
export class NuevaEntrega {
  protected readonly session = inject(Session);
  protected readonly rolEtiqueta = ROL_ETIQUETA;
  readonly items = FARMACIA_MENU;
  private readonly api = inject(FarmaciaApi);
  // Piezas por caja de cada clave: un escaneo cuenta hasta una caja completa.
  private readonly catalogo = inject(SeguridadMedicamentos);
  readonly buscandoPaciente = signal(false);
  // Intelisis no respondió: el paciente se captura a mano con los datos de la receta.
  readonly sinIntelisis = signal(false);
  readonly nombreManual = signal('');
  readonly guardando = signal(false);
  // Receta parcial que se está completando (HU29); sus claves no se cambian.
  readonly recetaExistente = signal<Receta | null>(null);
  // Lote que sale primero de cada clave de la receta (HU30 CA1).
  readonly fefo = signal<Record<string, LoteFarmacia | null>>({});

  // ---------- Paciente y receta ----------
  readonly modoPaciente = signal<ModoPaciente>('EXPEDIENTE');
  readonly busquedaPaciente = signal('');
  readonly paciente = signal<Paciente | null>(null);
  // Lo que ya se le entregó al paciente de estas claves en los últimos 6 meses (otra receta, Quimio u Hospitalización).
  readonly entregasPrevias = signal<EntregaPrevia[]>([]);
  readonly previasDeLaEntrega = computed(() => {
    const claves = new Set(this.cajas().map((c) => c.clave).filter(Boolean));
    return this.entregasPrevias().filter((p) => claves.has(p.clave));
  });
  readonly justificacionRepetida = signal('');
  // Receta repetida (misma clave en otro folio en 6 meses): no se escanea esa clave hasta "Permitir surtir" con justificación.
  readonly permitirRepetida = signal(false);
  readonly clavesRepetidas = computed(() => new Set(this.entregasPrevias().map((p) => p.clave)));
  /** Folio de otra receta que ya trae TODAS las claves de esta (receta idéntica), o null. */
  readonly recetaIdentica = computed(() => recetaIdentica(this.claves().map((c) => c.clave), this.entregasPrevias()));

  /** true (y avisa) si la clave ya se le entregó en otra receta y todavía no se dio "Permitir surtir". */
  private bloqueadaPorRepetida(clave: string): boolean {
    if (!clave || this.permitirRepetida() || !this.clavesRepetidas().has(clave)) return false;
    this.mostrarMensaje(`${clave} ya se le entregó en otra receta (ver aviso de arriba). Da "Permitir surtir" con la justificación para escanearla.`, 'error');
    return true;
  }

  permitirSurtir(): void {
    if (!this.justificacionRepetida().trim()) return this.mostrarMensaje('Escribe la justificación para surtirla otra vez.', 'error');
    this.permitirRepetida.set(true);
    this.mensaje.set('');
  }
  // Receta ya surtida que se puede resurtir con el mismo folio (paciente crónico).
  readonly porResurtir = signal<Receta | null>(null);
  readonly motivoResurtir = signal('');
  readonly resurtiendo = signal(false);
  readonly motivosResurtir = ['Tratamiento crónico (mismo esquema)', 'Indicación médica'];
  // Motivos rápidos cuando una clave se entrega incompleta.
  readonly motivosParcial = ['Sin existencia suficiente', 'El paciente no lo quiso'];
  // "Por periodos": no es faltante, así lo indicó el médico (ej. 2 cajas cada 2 meses). La receta vale hasta 1 año.
  readonly porPeriodos = POR_PERIODOS;
  readonly esPorPeriodos = esPorPeriodos;
  readonly recetaPorPeriodos = recetaPorPeriodos;
  readonly detallePeriodos = detallePeriodos;

  // Claves en las que se tocó "Otro": solo entonces aparece el campo para escribir el motivo (ej. "TEMPORAL").
  readonly otroMotivo = signal<ReadonlySet<string>>(new Set());

  /** El campo de texto se ve si tocaron "Otro" o si ya hay un motivo que no es de los botones. */
  escribeOtro(clave: string, motivo: string | null, rapidos: readonly string[]): boolean {
    return this.otroMotivo().has(clave) || (!!motivo?.trim() && !rapidos.includes(motivo) && !esPorPeriodos(motivo));
  }

  elegirOtro(clave: string): void {
    this.otroMotivo.update((s) => new Set(s).add(clave));
    this.cambiarMotivo(clave, '');
    setTimeout(() => document.getElementById('motivo-' + clave)?.focus());
  }

  /** Un botón rápido cierra el campo de "Otro". */
  elegirRapido(clave: string, motivo: string): void {
    this.otroMotivo.update((s) => { const n = new Set(s); n.delete(clave); return n; });
    this.cambiarMotivo(clave, motivo);
  }

  /** "Por periodos": casi siempre es tratamiento de 2 meses, así que se guarda solo; lo especial se escribe aparte. */
  readonly periodoEspecial = signal<ReadonlySet<string>>(new Set());

  elegirPorPeriodos(clave: string, motivoActual: string): void {
    this.otroMotivo.update((s) => { const n = new Set(s); n.delete(clave); return n; });
    if (!esPorPeriodos(motivoActual)) this.cambiarMotivo(clave, motivoPeriodos(PERIODO_COMUN));
  }

  /** Periodos de un clic; el primero es el de siempre y se pone solo. */
  readonly periodosRapidos = [PERIODO_COMUN, 'TX 1 mes', 'TX 3 meses'];

  elegirPeriodo(clave: string, periodo: string): void {
    this.periodoEspecial.update((s) => { const n = new Set(s); n.delete(clave); return n; });
    this.cambiarMotivo(clave, motivoPeriodos(periodo));
  }

  escribirPeriodoEspecial(clave: string): void {
    this.periodoEspecial.update((s) => new Set(s).add(clave));
    this.cambiarMotivo(clave, POR_PERIODOS);
  }

  cambiarDetallePeriodos(clave: string, detalle: string): void {
    this.cambiarMotivo(clave, motivoPeriodos(detalle));
  }


  diasDesde(fecha: string | null): number | null {
    return fecha ? Math.floor((Date.now() - new Date(fecha).getTime()) / 86_400_000) : null;
  }

  resurtir(): void {
    const receta = this.porResurtir();
    if (!receta || this.resurtiendo() || !this.motivoResurtir().trim()) return;
    this.resurtiendo.set(true);
    this.api.resurtirReceta(receta.folio, this.motivoResurtir().trim()).subscribe({
      next: (abierta) => {
        this.resurtiendo.set(false);
        this.cargarReceta(abierta.folio, false);
      },
      error: (error) => {
        this.resurtiendo.set(false);
        this.mostrarMensaje(mensajeDeError(error, 'No se pudo resurtir la receta.'), 'error');
      },
    });
  }
  // ---------- Cerrar receta de antes de HAERO (lo que falta ya se entregó antes, anotado en la hoja) ----------
  readonly cerrandoAntes = signal<string | null>(null);
  readonly motivoCierre = signal('');
  readonly guardandoCierre = signal(false);

  cerrarAntesHaero(receta: Receta): void {
    const motivo = this.motivoCierre().trim();
    if (this.guardandoCierre() || motivo.length < 10) return;
    this.guardandoCierre.set(true);
    this.api.cerrarRecetaAntesHaero(receta.folio, motivo).subscribe({
      next: () => {
        this.guardandoCierre.set(false);
        this.cerrandoAntes.set(null);
        this.motivoCierre.set('');
        this.limpiarTodo();
        this.mostrarMensaje(`Receta ${receta.folio} cerrada: lo que faltaba quedó como entregado antes de SICOMED. No se movió inventario.`, 'info');
      },
      error: (error) => {
        this.guardandoCierre.set(false);
        this.mostrarMensaje(mensajeDeError(error, 'No se pudo cerrar la receta.'), 'error');
      },
    });
  }

  // Al buscar por nombre puede haber varios pacientes que se llamen igual.
  readonly coincidencias = signal<Paciente[]>([]);
  readonly folioReceta = signal('');
  // Médico de la receta de Intelisis elegida (y su adscrito, si es otro).
  readonly medicoReceta = signal('');
  readonly avisoPaciente = signal('');

  readonly modosPaciente: { valor: ModoPaciente; etiqueta: string; placeholder: string }[] = [
    { valor: 'EXPEDIENTE', etiqueta: 'Expediente', placeholder: 'Escribe o escanea el número de expediente' },
    { valor: 'NOMBRE', etiqueta: 'Nombre', placeholder: 'Nombre y apellidos del paciente' },
    { valor: 'CURP', etiqueta: 'CURP', placeholder: 'CURP de 18 caracteres' },
    { valor: 'FOLIO', etiqueta: 'Folio de receta', placeholder: 'Folio interno o folio AAMATES de la receta (6 dígitos)' },
  ];
  // Recetas firmadas del paciente en Intelisis: al elegir una se llenan el folio y las claves.
  readonly recetasIntelisis = signal<RecetaIntelisis[]>([]);
  // En Intelisis siguen apareciendo aunque ya se hayan surtido completas en Farmacia: esas van aparte, escondidas
  // (se pueden abrir para resurtir o para surtir lo que nunca se guardó).
  readonly recetasPorSurtir = computed(() => this.recetasIntelisis().filter((r) => r.estadoEnHaero !== 'SURTIDA'));
  readonly recetasSurtidas = computed(() => this.recetasIntelisis().filter((r) => r.estadoEnHaero === 'SURTIDA'));
  readonly verSurtidas = signal(false);
  readonly cargandoRecetas = signal(false);
  readonly placeholderPaciente = computed(() => this.modosPaciente.find((modo) => modo.valor === this.modoPaciente())!.placeholder);

  // Lo que el paciente ya recibió en los últimos 30 días: para que no se lleve una dosis dos veces.
  readonly recientes = signal<EntregaReciente[]>([]);
  // Día en que de verdad se surtió: de inicio hoy; si se captura después, se pone el día real (queda registrado).
  readonly hoySurtido = new Date().toLocaleDateString('en-CA');
  readonly inicioAnio = `${new Date().getFullYear()}-01-01`;
  readonly fechaSurtido = signal(this.hoySurtido);

  // La entrega recién guardada: para imprimir su hoja de baja.
  readonly ultimaEntrega = signal<number | null>(null);
  private readonly cargarRecientes = effect(() => {
    const expediente = this.paciente()?.expediente;
    if (!expediente) {
      this.recientes.set([]);
      return;
    }
    untracked(() =>
      this.api.entregasRecientes(expediente, DIAS_RECETA_REPETIDA).subscribe({ next: (lista) => this.recientes.set(lista), error: () => this.recientes.set([]) }),
    );
  });
  /** Por clave, la entrega más reciente de OTRA receta (las de la misma receta son su entrega parcial). */
  readonly yaRecibio = computed(() => {
    const folio = this.folioReceta().trim().toUpperCase();
    const porClave = new Map<string, EntregaReciente>();
    for (const r of this.recientes()) {
      if (r.folioReceta.toUpperCase() !== folio && !porClave.has(r.clave)) porClave.set(r.clave, r);
    }
    return porClave;
  });

  cantidadIndicada = 0;
  readonly claves = signal<ClaveReceta[]>([]);
  // Receta larga: en el paso 1 se ven las primeras y las demás con "Ver las otras N claves".
  readonly CLAVES_A_LA_VISTA = 4;
  readonly verTodasClaves = signal(false);
  readonly clavesVisibles = computed(() =>
    this.verTodasClaves() ? this.claves() : this.claves().slice(0, this.CLAVES_A_LA_VISTA),
  );
  /** Claves escondidas que traen algún aviso (ya se le entregó, faltante anterior, sin piezas): para no pasarlas por alto. */
  readonly avisosOcultos = computed(() => {
    if (this.verTodasClaves()) return 0;
    const recibio = this.yaRecibio();
    const sugerencias = this.sugerenciasClave();
    return this.claves().slice(this.CLAVES_A_LA_VISTA)
      .filter((item) => recibio.get(item.clave) || (item.historial?.length ?? 0) > 0 || (!this.recetaExistente() && sugerencias[item.clave])).length;
  });
  readonly clavesEnReceta = computed(() => this.claves().map((item) => item.clave));
  readonly elegida = signal<Medicamento | null>(null);

  // ---------- Cajas escaneadas ----------
  codigoEscaneado = '';
  readonly camaraAbierta = signal(false);
  readonly cajas = signal<CajaEscaneada[]>([]);
  private siguienteId = 1;
  private readonly campoCodigo = viewChild<ElementRef<HTMLInputElement>>('campoCodigo');

  readonly mensaje = signal('');
  readonly tipoMensaje = signal<'info' | 'error' | 'warn'>('info');

  // Cada clave de la receta con lo entregado y su estado (HU29).
  readonly resumen = computed(() =>
    this.claves().map((item) => {
      const entregada = this.cajas()
        .filter((caja) => caja.clave === item.clave)
        .reduce((total, caja) => total + (caja.piezas || 0), 0);
      let estado: EstadoClave = 'SIN_ENTREGAR';
      if (item.noDispensada) estado = 'NO_DISPENSADA';
      else if (entregada >= item.indicada) estado = 'COMPLETA';
      else if (entregada > 0) estado = 'PARCIAL';
      const porPeriodos = estado === 'PARCIAL' && esPorPeriodos(item.motivo);
      // Más de lo que alcanza para 2 meses según la indicación del médico: se entrega solo con justificación.
      const masDeDosMeses = item.piezasDosMeses != null && entregada > item.piezasDosMeses;
      return { ...item, entregada, pendiente: Math.max(0, item.indicada - entregada), estado, porPeriodos, excede: entregada > item.indicada, masDeDosMeses };
    }),
  );

  // Menos piezas de las que pide la receta: casi siempre es un error al escribirlas a mano (39 en vez de 40), no una
  // entrega parcial. Se avisa en el renglón y al confirmar se pregunta. "Por periodos" no: se da menos a propósito.
  readonly noCoinciden = computed(() => this.resumen().filter((item) => !item.noDispensada && !item.porPeriodos && item.entregada > 0 && item.entregada < item.indicada));

  readonly estadoReceta = computed<EstadoClave | null>(() => {
    const lista = this.resumen();
    if (!lista.length) return null;
    if (lista.every((item) => item.estado === 'COMPLETA')) return 'COMPLETA';
    if (lista.every((item) => item.estado === 'NO_DISPENSADA')) return 'NO_DISPENSADA';
    if (lista.some((item) => item.estado === 'COMPLETA' || item.estado === 'PARCIAL')) return 'PARCIAL';
    return 'SIN_ENTREGAR';
  });

  // Lo que falta para poder confirmar, en el orden en que se captura.
  readonly faltantes = computed(() => {
    const faltan: string[] = [];
    if (!this.paciente()) faltan.push('buscar y elegir al paciente por expediente, nombre o CURP');
    if (!this.folioReceta().trim()) faltan.push('el folio de la receta');
    if (!this.claves().length) faltan.push('al menos una clave de la receta');
    if (this.resumen().some((item) => item.excede)) faltan.push('corregir las claves con más piezas de las indicadas');
    if (this.resumen().some((item) => item.noDispensada && !item.motivo.trim())) faltan.push('el motivo de las claves no dispensadas');
    const conExistencia = this.resumen().filter((item) => this.existenciaQueContradice(item)).map((item) => item.clave);
    if (conExistencia.length) faltan.push(`otro motivo para ${conExistencia.join(', ')}: sí hay existencia en Farmacia`);
    if (this.cajas().some((caja) => !caja.clave || !(caja.piezas > 0))) faltan.push('la clave y las piezas de cada caja');
    if (!this.cajas().length && !this.claves().some((item) => item.noDispensada)) faltan.push('escanear al menos una caja o marcar las claves no dispensadas');
    else {
      const sinEntregar = this.resumen().filter((item) => item.estado === 'SIN_ENTREGAR').map((item) => item.clave);
      if (sinEntregar.length) faltan.push(`escanear o marcar como no dispensada: ${sinEntregar.join(', ')}`);
    }
    if (this.resumen().some((item) => item.estado === 'PARCIAL' && !item.motivo.trim())) faltan.push('el motivo de las claves que se entregan incompletas');
    if (this.previasDeLaEntrega().length && !this.justificacionRepetida().trim()) faltan.push('la justificación (ya se le entregó en los últimos 6 meses)');
    return faltan;
  });

  readonly estadoTexto: Record<EstadoClave, string> = {
    COMPLETA: 'Completa',
    PARCIAL: 'Parcial',
    NO_DISPENSADA: 'No dispensada',
    SIN_ENTREGAR: 'Sin entregar',
  };

  constructor() {
    this.catalogo.cargar();
    // Al cambiar el paciente o las claves de la receta, se revisa si ya se le entregaron en los últimos 6 meses.
    effect(() => {
      const expediente = this.paciente()?.expediente;
      const claves = this.claves().map((c) => c.clave).filter(Boolean);
      const folio = this.folioReceta().trim();
      untracked(() => {
        if (!expediente || !claves.length) return this.entregasPrevias.set([]);
        this.api.entregasPrevias(expediente, claves, folio || undefined, DIAS_RECETA_REPETIDA).subscribe({
          next: (previas) => {
            // Otras claves repetidas que antes no estaban: se vuelve a pedir permiso.
            const antes = this.clavesRepetidas();
            if (previas.some((p) => !antes.has(p.clave))) this.permitirRepetida.set(false);
            this.entregasPrevias.set(previas);
          },
          error: () => this.entregasPrevias.set([]),
        });
      });
    });
    // Desde Recetas parciales (HU29) se llega con el folio para completar esa receta.
    const folio = inject(ActivatedRoute).snapshot.queryParamMap.get('receta');
    if (folio) this.cargarReceta(folio, false);
  }

  // preguntar = false cuando ya se eligió completarla (desde Recetas parciales o al resurtir).
  private cargarReceta(folio: string, preguntar = true): void {
    this.api.receta(folio).subscribe({
      next: (receta) => {
        // Ya surtida completa: se ofrece resurtirla (misma receta, mismas cantidades) en vez de solo avisar.
        if (receta.estado === 'SURTIDA') {
          this.porResurtir.set(receta);
          this.motivoResurtir.set('');
          this.revisarLoQueFalto(receta.folio);
          return;
        }
        this.porResurtir.set(null);
        // Ya se surtió en parte: primero se pregunta, mostrando lo que ya se le dio.
        if (preguntar) {
          this.porCompletar.set(receta);
          return;
        }
        this.completarReceta(receta);
      },
      error: (error) => this.mostrarMensaje(mensajeDeError(error, `No se pudo cargar la receta ${folio}.`), 'error'),
    });
  }

  // Receta parcial encontrada por folio: "¿Surtir lo que falta?".
  readonly porCompletar = signal<Receta | null>(null);

  /**
   * Receta ya surtida: medicamentos de su receta de Intelisis que nunca se surtieron porque no quedaron guardados
   * (el médico los escribió sin clave o con una que no existe y en la primera visita no se eligió la correcta, o se
   * quitaron sin motivo). Se pueden surtir sin reabrir lo demás de la receta.
   */
  readonly loQueFalto = signal<{ noGuardadas: ClaveNoGuardada[]; sinClave: string[] }>({ noGuardadas: [], sinClave: [] });

  private revisarLoQueFalto(folio: string): void {
    this.loQueFalto.set({ noGuardadas: [], sinClave: [] });
    this.api.clavesNoGuardadas(folio).subscribe({
      next: (lista) => { if (this.porResurtir()?.folio === folio) this.loQueFalto.update((f) => ({ ...f, noGuardadas: lista })); },
    });
    this.api.recetaDeIntelisis(folio).subscribe({
      next: (r) => {
        if (this.porResurtir()?.folio !== folio) return;
        this.loQueFalto.update((f) => ({ ...f, sinClave: r.partidas.filter((p) => !p.enCatalogo).map((p) => p.medicamento) }));
      },
    });
  }

  /** Desde una receta ya surtida: se abre solo para lo que nunca se surtió (lo demás no se reabre). */
  surtirLoQueFalto(): void {
    const receta = this.porResurtir();
    if (!receta) return;
    this.porResurtir.set(null);
    this.completarReceta(receta);
  }

  completarReceta(receta: Receta): void {
        this.porCompletar.set(null);
        this.recetaExistente.set(receta);
        this.folioReceta.set(receta.folio);
        this.medicoReceta.set(receta.medico ? receta.medico + (receta.medicoAdscrito ? ` (adscrito: ${receta.medicoAdscrito})` : '') : '');
        this.paciente.set({ nombre: receta.paciente, expediente: receta.expediente, curp: receta.curp });
        // Solo lo pendiente de cada clave: eso es lo que falta entregar.
        this.claves.set(
          receta.claves
            .filter((clave) => clave.pendiente > 0)
            .map((clave) => ({
              clave: clave.clave,
              medicamento: clave.medicamento,
              piezasPorCaja: clave.piezasPorCaja,
              indicada: clave.pendiente,
              // Al volver por lo que faltó, la clave se intenta surtir otra vez: la marca anterior queda en su historial.
              noDispensada: false,
              // Si se venía surtiendo por periodos, el siguiente bloque también (si se da todo lo que falta, queda completa).
              // Con lo que anotaron la vez pasada (ej. "TX 2 meses"), que se puede cambiar.
              motivo: esPorPeriodos(clave.historialFaltantes?.at(-1)?.motivo) ? clave.historialFaltantes!.at(-1)!.motivo : '',
              historial: clave.historialFaltantes ?? [],
            })),
        );
        this.claves().forEach((clave) => this.cargarFefo(clave.clave));
        this.mostrarMensaje(receta.estado === 'SURTIDA'
          ? `Receta ${receta.folio}: ya se había surtido. Solo se surte lo que nunca se guardó (abajo); lo demás no se reabre.`
          : `Completando la receta ${receta.folio}: se muestran solo las piezas pendientes de cada clave.`, 'info');
        // Claves de la receta de Intelisis que no quedaron guardadas (se quitaron en otra visita): se proponen.
        this.noGuardadas.set([]);
        this.quitadas.set([]);
        this.api.clavesNoGuardadas(receta.folio).subscribe({
          next: (lista) => this.noGuardadas.set(lista),
          error: () => this.noGuardadas.set([]),
        });
        // Lo que el médico escribió sin clave del catálogo y nunca se surtió: también aquí se elige su clave.
        this.sinClave.set([]);
        this.api.recetaDeIntelisis(receta.folio).subscribe({
          next: (r) => {
            this.sinClave.set(r.partidas.filter((p) => !p.enCatalogo).map((p) => ({ claveIndicada: p.claveIndicada, medicamento: p.medicamento, cantidad: p.cantidad })));
            this.buscarSugerenciasClave();
          },
          error: () => this.sinClave.set([]),
        });
  }

  /** Última entrega de una receta (fecha y quién), para la pregunta de "¿Surtir lo que falta?". */
  ultimaDe(receta: Receta): { fecha: string; usuario: string } | null {
    const e = receta.entregas[receta.entregas.length - 1];
    return e ? { fecha: e.fecha, usuario: e.usuario } : null;
  }

  private cargarFefo(clave: string): void {
    this.api.loteFefo(clave).subscribe({
      next: (lote) => this.fefo.update((actual) => ({ ...actual, [clave]: lote })),
      error: () => this.fefo.update((actual) => ({ ...actual, [clave]: null })),
    });
  }

  // Lotes que salen primero de las claves de la receta, para la nota FEFO.
  readonly lotesFefo = computed(() =>
    this.claves().map((item) => ({ clave: item.clave, lote: this.fefo()[item.clave] })),
  );

  cambiarModoPaciente(modo: ModoPaciente): void {
    this.modoPaciente.set(modo);
    this.busquedaPaciente.set('');
    this.coincidencias.set([]);
    this.avisoPaciente.set('');
  }

  cambiarBusquedaPaciente(valor: string): void {
    // La CURP siempre va en mayúsculas.
    this.busquedaPaciente.set(this.modoPaciente() === 'CURP' ? valor.toUpperCase() : valor);
  }

  buscarPaciente(): void {
    const texto = this.busquedaPaciente().trim();
    const modo = this.modoPaciente();
    if (!texto) {
      this.avisoPaciente.set(this.placeholderPaciente() + '.');
      return;
    }
    if (modo === 'CURP' && !PATRON_CURP.test(texto)) {
      this.avisoPaciente.set(`La CURP no tiene el formato correcto (18 caracteres, por ejemplo GOMA850312MOCRRN09). Lleva ${texto.length}.`);
      return;
    }
    if (modo === 'NOMBRE' && texto.replace(/\s/g, '').length < MINIMO_NOMBRE) {
      this.avisoPaciente.set(`Escribe al menos ${MINIMO_NOMBRE} letras del nombre.`);
      return;
    }
    if (modo === 'FOLIO') {
      this.buscarPorFolio(texto);
      return;
    }
    // HU28 CA1: el paciente se lee de Intelisis en solo lectura. Por nombre puede haber varios.
    this.buscandoPaciente.set(true);
    this.avisoPaciente.set('Buscando en Intelisis…');
    this.coincidencias.set([]);
    this.api.buscarPacientes(modo, texto).subscribe({
      next: (lista) => {
        this.buscandoPaciente.set(false);
        if (lista.length === 1) {
          this.elegirPaciente(lista[0]);
        } else if (lista.length > 1) {
          this.coincidencias.set(lista);
          this.avisoPaciente.set(`${lista.length} pacientes coinciden${lista.length === 20 ? ' (se muestran los primeros 20; escribe más datos)' : ''}. Elige el de la receta.`);
        } else {
          this.avisoPaciente.set('No se encontró ningún paciente con ese dato en Intelisis.');
        }
      },
      error: (error) => {
        this.buscandoPaciente.set(false);
        this.sinIntelisis.set(error instanceof HttpErrorResponse && error.status === 503);
        this.avisoPaciente.set(mensajeDeError(error, 'No se pudo buscar al paciente en Intelisis.'));
      },
    });
  }

  // Sin Intelisis: se usan los datos de la receta tal como vienen.
  usarPacienteManual(): void {
    const nombre = this.nombreManual().trim();
    if (!nombre) {
      this.avisoPaciente.set('Escribe el nombre del paciente como viene en la receta.');
      return;
    }
    const texto = this.busquedaPaciente().trim();
    this.elegirPaciente({
      nombre,
      expediente: this.modoPaciente() === 'EXPEDIENTE' && texto ? texto : null,
      curp: this.modoPaciente() === 'CURP' && texto ? texto : null,
    });
    this.sinIntelisis.set(false);
    this.nombreManual.set('');
  }

  elegirPaciente(paciente: Paciente): void {
    this.paciente.set(paciente);
    this.coincidencias.set([]);
    this.avisoPaciente.set('');
    if (paciente.expediente && !this.recetaExistente()) this.cargarRecetasIntelisis(paciente.expediente);
  }

  private cargarRecetasIntelisis(expediente: string): void {
    this.cargandoRecetas.set(true);
    this.recetasIntelisis.set([]);
    this.api.recetasDelPaciente(expediente).subscribe({
      next: (lista) => {
        this.cargandoRecetas.set(false);
        this.recetasIntelisis.set(lista);
      },
      error: () => this.cargandoRecetas.set(false),
    });
  }

  private buscarPorFolio(folio: string): void {
    this.buscandoPaciente.set(true);
    this.avisoPaciente.set('Buscando la receta en Intelisis…');
    this.api.recetaDeIntelisis(folio).subscribe({
      next: (receta) => {
        this.buscandoPaciente.set(false);
        this.avisoPaciente.set('');
        this.usarRecetaIntelisis(receta);
      },
      error: (error) => {
        this.buscandoPaciente.set(false);
        this.sinIntelisis.set(error instanceof HttpErrorResponse && error.status === 503);
        this.avisoPaciente.set(mensajeDeError(error, 'No se pudo buscar la receta en Intelisis.'));
      },
    });
  }

  // Llena paciente, folio y claves con la receta de Intelisis; si ya está en SICOMED, se completa.
  usarRecetaIntelisis(receta: RecetaIntelisis): void {
    if (!receta.folio) return this.mostrarMensaje('Esa receta no tiene folio en Intelisis; captúrala a mano.', 'error');
    if (receta.estadoEnHaero === 'SURTIDA') return this.cargarReceta(receta.folio);
    if (receta.estadoEnHaero) {
      this.cargarReceta(receta.folio);
      return;
    }
    if (!this.paciente()) this.paciente.set(receta.paciente);
    this.recetasIntelisis.set([]);
    this.sinClave.set(receta.partidas.filter((p) => !p.enCatalogo).map((p) => ({ claveIndicada: p.claveIndicada, medicamento: p.medicamento, cantidad: p.cantidad })));
    this.folioReceta.set(receta.folio);
    this.medicoReceta.set(receta.medico ? receta.medico + (receta.medicoAdscrito ? ` (adscrito: ${receta.medicoAdscrito})` : '') : '');
    // Si una clave viene en varios renglones, se suma lo indicado.
    const porClave = new Map<string, ClaveReceta>();
    for (const partida of receta.partidas.filter((p) => p.enCatalogo && p.clave)) {
      const actual = porClave.get(partida.clave!);
      if (actual) {
        actual.indicada += partida.cantidad;
        actual.piezasDosMeses = actual.piezasDosMeses != null && partida.piezasDosMeses != null ? actual.piezasDosMeses + partida.piezasDosMeses : null;
        actual.indicacion = [actual.indicacion, partida.indicacion].filter(Boolean).join(' / ') || null;
      } else porClave.set(partida.clave!, { clave: partida.clave!, medicamento: partida.medicamento, piezasPorCaja: partida.piezasPorCaja, indicada: partida.cantidad, noDispensada: false, motivo: '', claveIndicada: partida.claveIndicada,
        indicacion: partida.indicacion, piezasDosMeses: partida.piezasDosMeses, justificacionDosMeses: '' });
    }
    this.claves.set([...porClave.values()]);
    this.buscarSugerenciasClave();
    this.claves().forEach((clave) => this.cargarFefo(clave.clave));
    const sinClave = receta.partidas.filter((p) => !p.enCatalogo).map((p) => p.medicamento);
    // Por folio sale cualquier receta: se avisa si no está firmada o si tiene más de 30 días (no bloquea).
    const avisos: string[] = [];
    if (receta.estatus && receta.estatus !== 'FIRMADO') avisos.push(`No está firmada en Intelisis (${receta.estatus}): confírmala con el médico antes de surtir.`);
    const dias = receta.fecha ? Math.floor((Date.now() - new Date(receta.fecha).getTime()) / 86_400_000) : 0;
    if (dias > 30) avisos.push(`Es del ${receta.fecha!.slice(0, 10).split('-').reverse().join('/')} (hace ${dias} días): revisa que siga vigente.`);
    if (sinClave.length) avisos.push(`Sin clave del catálogo (agrégalas a mano si se surten): ${sinClave.join(', ')}.`);
    this.mostrarMensaje(
      `Receta ${receta.folio} cargada de Intelisis con ${porClave.size} ${porClave.size === 1 ? 'clave' : 'claves'}. Revisa las piezas indicadas.` +
        (avisos.length ? ' ' + avisos.join(' ') : ''),
      avisos.length ? 'warn' : 'info',
    );
  }

  cambiarPaciente(): void {
    if (this.recetaExistente()) return;
    this.recetasIntelisis.set([]);
    this.paciente.set(null);
    this.busquedaPaciente.set('');
  }

  // ---------- Cambiar clave (el médico escribió una que no es) ----------
  // Lo que Intelisis trae sin clave del catálogo (o con una que no existe): se elige su clave para surtirlo.
  readonly sinClave = signal<{ claveIndicada: string | null; medicamento: string; cantidad: number }[]>([]);
  readonly clavePara = signal<{ claveIndicada: string | null; medicamento: string; claveActual: string | null; indicada: number } | null>(null);
  readonly sugerenciasClave = signal<Record<string, ClaveHermana>>({});

  private buscarSugerenciasClave(): void {
    const claves = [...this.claves().map((c) => c.clave), ...this.sinClave().map((s) => s.claveIndicada)].filter((c): c is string => !!c);
    if (!claves.length) return this.sugerenciasClave.set({});
    this.api.sugerenciasClave(claves).subscribe({ next: (s) => this.sugerenciasClave.set(s), error: () => this.sugerenciasClave.set({}) });
  }

  /** Cualquier clave de la lista (de Intelisis o agregada a mano): se cambia por la que de verdad se surte. */
  abrirCambioClave(item: ClaveReceta): void {
    this.clavePara.set({ claveIndicada: item.claveIndicada ?? item.clave, medicamento: item.medicamento, claveActual: item.clave, indicada: item.indicada });
  }

  // Se cambia aquí mismo (no se vuelve a leer de Intelisis: también sirve para lo capturado a mano). Ya guardada en SICOMED no se cambia.
  claveCambiada(nueva: ClaveCambiada): void {
    const cambio = this.clavePara();
    this.clavePara.set(null);
    if (!cambio) return;
    const anterior = cambio.claveActual;
    const receta = this.recetaExistente();
    if (receta && !anterior) {
      // Receta ya guardada: el cambio quedó para este folio, así que Intelisis ya la manda con la clave elegida (y con
      // sus piezas bien calculadas). Se agrega como las claves que no se guardaron.
      this.sinClave.update((lista) => lista.filter((s) => !(s.claveIndicada === cambio.claveIndicada && s.medicamento === cambio.medicamento)));
      this.api.clavesNoGuardadas(receta.folio).subscribe({
        next: (lista) => {
          const deIntelisis = lista.find((n) => n.clave === nueva.clave);
          this.noGuardadas.set(lista.filter((n) => n.clave !== nueva.clave && !this.claves().some((c) => c.clave === n.clave)));
          if (deIntelisis && !this.claves().some((c) => c.clave === nueva.clave)) {
            this.agregarNoGuardada(deIntelisis);
            this.buscarSugerenciasClave();
            this.mostrarMensaje(`${cambio.medicamento}: se surte con ${nueva.clave} (${nueva.nombre}). Escanea sus cajas.`, 'info');
          } else {
            this.mostrarMensaje(`Se guardó ${nueva.clave} para ${cambio.medicamento}, pero no se pudo agregar a esta receta. Vuelve a cargar el folio.`, 'warn');
          }
        },
        error: () => this.mostrarMensaje('No se pudo releer la receta de Intelisis. Vuelve a cargar el folio.', 'warn'),
      });
      return;
    }
    if (anterior) {
      this.cajas.update((lista) => lista.map((caja) => (caja.clave === anterior ? { ...caja, clave: '' } : caja)));
    } else {
      this.sinClave.update((lista) => lista.filter((s) => !(s.claveIndicada === cambio.claveIndicada && s.medicamento === cambio.medicamento)));
    }
    const yaEsta = this.claves().find((c) => c.clave === nueva.clave && c.clave !== anterior);
    this.claves.update((lista) => {
      const sinAnterior = lista.filter((c) => c.clave !== anterior);
      if (yaEsta) return sinAnterior.map((c) => (c.clave === nueva.clave ? { ...c, indicada: c.indicada + cambio.indicada } : c));
      const reemplazo: ClaveReceta = { clave: nueva.clave, medicamento: nueva.nombre, piezasPorCaja: this.catalogo.piezasPorCaja(nueva.clave),
        indicada: cambio.indicada, noDispensada: false, motivo: '', claveIndicada: cambio.claveIndicada };
      const i = lista.findIndex((c) => c.clave === anterior);
      return i < 0 ? [...sinAnterior, reemplazo] : [...lista.slice(0, i), reemplazo, ...lista.slice(i + 1)];
    });
    this.cargarFefo(nueva.clave);
    this.buscarSugerenciasClave();
    this.recalcularDeIntelisis(nueva.clave);
    this.mostrarMensaje(`Se cambió ${cambio.claveIndicada ?? cambio.medicamento} por ${nueva.clave} (${nueva.nombre})${nueva.paraTodos ? ' para todos' : ' en esta receta'}.`, 'info');
  }

  /**
   * Intelisis manda cajas: las piezas salen de las piezas por caja de la clave, que lo que llegó sin clave no tenía
   * (apalutamida: "4" en vez de 4 cajas en piezas). Ya guardado el cambio, el servidor la vuelve a leer con la clave
   * nueva y trae piezas, indicación y tope de 2 meses bien calculados. Si no viene de Intelisis, se queda como está.
   */
  private recalcularDeIntelisis(clave: string): void {
    const folio = this.folioReceta().trim();
    if (!folio || this.recetaExistente()) return;
    this.api.recetaDeIntelisis(folio).subscribe({
      next: (receta) => {
        const partidas = receta.partidas.filter((p) => p.enCatalogo && p.clave === clave);
        if (!partidas.length) return;
        const dosMeses = partidas.every((p) => p.piezasDosMeses != null) ? partidas.reduce((s, p) => s + p.piezasDosMeses!, 0) : null;
        this.claves.update((lista) => lista.map((c) => c.clave !== clave ? c : {
          ...c, piezasPorCaja: partidas[0].piezasPorCaja, indicada: partidas.reduce((s, p) => s + p.cantidad, 0),
          indicacion: partidas.map((p) => p.indicacion).filter(Boolean).join(' / ') || null, piezasDosMeses: dosMeses,
          indicadaReceta: undefined, motivoCorreccion: undefined,
        }));
      },
      error: () => this.mostrarMensaje(`No se pudo releer la receta de Intelisis: revisa a mano las piezas indicadas de ${clave}.`, 'warn'),
    });
  }

  // ---------- Claves de la receta ----------
  elegirMedicamento(medicamento: Medicamento): void {
    this.elegida.set(medicamento);
  }

  agregarClave(): void {
    const medicamento = this.elegida();
    if (!medicamento) {
      this.mostrarMensaje('Busca y elige la clave de la receta.', 'error');
      return;
    }
    if (this.recetaExistente()) {
      this.mostrarMensaje('Al completar una receta no se agregan claves nuevas.', 'error');
      return;
    }
    if (!Number.isInteger(this.cantidadIndicada) || this.cantidadIndicada <= 0) {
      this.mostrarMensaje('La cantidad indicada debe ser un número entero de piezas mayor a cero.', 'error');
      return;
    }
    this.claves.update((lista) => [
      ...lista,
      {
        clave: medicamento.clave,
        medicamento: medicamento.nombreGenerico,
        piezasPorCaja: medicamento.piezasPorCaja,
        indicada: this.cantidadIndicada,
        noDispensada: false,
        motivo: '',
      },
    ]);
    this.cargarFefo(medicamento.clave);
    this.elegida.set(null);
    this.cantidadIndicada = 0;
    this.mensaje.set('');
  }

  // ---------- Quitar una clave: solo si no corresponde a la receta (si no se entrega hoy es "No dispensada") ----------
  readonly motivosQuitar = ['El médico se equivocó de clave', 'No corresponde a la receta'];
  /** Clave a la que se le dio "Quitar" y espera confirmación con su motivo. */
  readonly porQuitar = signal<string | null>(null);
  readonly motivoQuitar = signal('');
  readonly otroMotivoQuitar = signal(false);
  /** Claves de la receta de Intelisis quitadas a propósito en esta visita (se guardan con su motivo). */
  readonly quitadas = signal<{ clave: string; motivo: string }[]>([]);
  /** Claves de Intelisis que no quedaron guardadas en una visita anterior: el despachador decide si se surten. */
  readonly noGuardadas = signal<ClaveNoGuardada[]>([]);

  quitarClave(clave: string): void {
    const item = this.claves().find((c) => c.clave === clave);
    // Una clave escrita a mano (no viene de la receta de Intelisis) se quita sin preguntar.
    if (item && !item.agregada && item.claveIndicada == null) return this.quitarDeLaLista(clave);
    this.porQuitar.set(clave);
    this.motivoQuitar.set('');
    this.otroMotivoQuitar.set(false);
  }

  elegirMotivoQuitar(motivo: string | null): void {
    this.otroMotivoQuitar.set(motivo == null);
    this.motivoQuitar.set(motivo ?? '');
    if (motivo == null) setTimeout(() => document.getElementById('motivo-quitar')?.focus());
  }

  confirmarQuitar(): void {
    const clave = this.porQuitar();
    const motivo = this.motivoQuitar().trim();
    if (!clave || !motivo) return;
    const item = this.claves().find((c) => c.clave === clave);
    if (item?.agregada) {
      // Se había agregado de las que no quedaron guardadas: regresa a la lista para decidir otra vez.
      this.noGuardadas.update((lista) => [...lista, { clave: item.clave, medicamento: item.medicamento, piezasPorCaja: item.piezasPorCaja, piezasIndicadas: item.indicada }]);
    } else {
      this.quitadas.update((lista) => [...lista.filter((q) => q.clave !== clave), { clave, motivo }]);
    }
    this.quitarDeLaLista(clave);
    this.porQuitar.set(null);
  }

  /** En lugar de quitarla: se queda en la receta como no dispensada (así se surte en la siguiente visita). */
  mejorNoDispensada(): void {
    const clave = this.porQuitar();
    this.porQuitar.set(null);
    if (clave) this.marcarNoDispensada(clave, true);
  }

  private quitarDeLaLista(clave: string): void {
    this.claves.update((lista) => lista.filter((item) => item.clave !== clave));
    // Las cajas de esa clave se quedan para asignarlas a otra.
    this.cajas.update((lista) => lista.map((caja) => (caja.clave === clave ? { ...caja, clave: '' } : caja)));
  }

  agregarNoGuardada(n: ClaveNoGuardada): void {
    this.noGuardadas.update((lista) => lista.filter((x) => x.clave !== n.clave));
    this.claves.update((lista) => [...lista, {
      clave: n.clave, medicamento: n.medicamento, piezasPorCaja: n.piezasPorCaja, indicada: n.piezasIndicadas,
      noDispensada: false, motivo: '', historial: [], agregada: true,
    }]);
    this.cargarFefo(n.clave);
  }

  /** No se surte (se quitó con razón): se guarda con el motivo y ya no se vuelve a proponer. */
  descartarNoGuardada(n: ClaveNoGuardada): void {
    this.noGuardadas.update((lista) => lista.filter((x) => x.clave !== n.clave));
    this.quitadas.update((lista) => [...lista.filter((q) => q.clave !== n.clave), { clave: n.clave, motivo: 'No corresponde a la receta (revisado al surtir lo que falta)' }]);
  }

  marcarNoDispensada(clave: string, valor: boolean): void {
    // De por sí el motivo es "Sin existencia" (se puede cambiar por otro); el backend revisa que sea cierto.
    this.claves.update((lista) =>
      lista.map((item) =>
        item.clave === clave
          ? { ...item, noDispensada: valor, motivo: !valor ? '' : item.motivo.trim() || 'Sin existencia' }
          : item,
      ),
    );
    if (valor) this.cajas.update((lista) => lista.filter((caja) => caja.clave !== clave));
  }

  readonly motivosNoDispensada = ['Sin existencia', 'El paciente no lo quiso'];

  /** "Sin existencia" en una clave que sí tiene lote en Farmacia: el servidor no lo acepta, hay que poner el motivo real. */
  existenciaQueContradice(item: { clave: string; noDispensada: boolean; motivo: string }): LoteFarmacia | null {
    if (!item.noDispensada || !diceSinExistencia(item.motivo)) return null;
    return this.fefo()[item.clave] ?? null;
  }

  /** Desde el menú ⋯ del resumen: marca o quita "No dispensada" y deja el cursor en el motivo. */
  alternarNoDispensada(clave: string, valor: boolean): void {
    this.marcarNoDispensada(clave, valor);
    if (valor) setTimeout(() => (document.getElementById(`motivo-${clave}`) as HTMLInputElement | null)?.focus());
  }

  // Motivos rápidos para entregar más de 2 meses.
  readonly motivosDosMeses = ['Paciente foráneo', 'Indicación médica', 'Tratamiento crónico'];
  readonly otroDosMeses = signal<ReadonlySet<string>>(new Set());

  cambiarJustificacionDosMeses(clave: string, texto: string, otro = false): void {
    this.otroDosMeses.update((s) => { const n = new Set(s); if (otro) n.add(clave); else if (this.motivosDosMeses.includes(texto)) n.delete(clave); return n; });
    this.claves.update((lista) => lista.map((item) => (item.clave === clave ? { ...item, justificacionDosMeses: texto } : item)));
    if (otro) setTimeout(() => document.getElementById('dos-meses-' + clave)?.focus());
  }

  // La receta de Intelisis trae un número sin unidad: si se leyó mal (4 cajas tomadas como 4 piezas), se corrige aquí.
  readonly motivosCorreccion = ['La receta era en cajas', 'Recetado por pieza'];

  corregirIndicada(clave: string, piezas: number | null): void {
    this.claves.update((lista) => lista.map((item) => {
      if (item.clave !== clave) return item;
      const original = item.indicadaReceta ?? item.indicada;
      return piezas == null || piezas === original
        ? { ...item, indicada: original, indicadaReceta: undefined, motivoCorreccion: undefined }
        : { ...item, indicada: piezas, indicadaReceta: original, motivoCorreccion: item.motivoCorreccion ?? '' };
    }));
  }

  cambiarMotivoCorreccion(clave: string, motivo: string): void {
    this.claves.update((lista) => lista.map((item) => (item.clave === clave ? { ...item, motivoCorreccion: motivo } : item)));
  }

  cambiarMotivo(clave: string, motivo: string): void {
    this.claves.update((lista) => lista.map((item) => (item.clave === clave ? { ...item, motivo } : item)));
  }

  // ---------- Cajas ----------
  escanear(): void {
    const codigo = this.codigoEscaneado.trim();
    if (!codigo) {
      this.mostrarMensaje('Escanea o captura el código de barras de la caja.', 'error');
      return;
    }
    const gs1 = leerGs1(codigo);
    if (!gs1?.lote) {
      this.mostrarMensaje('Este código no trae lote (no es GS1): al guardar se toma el lote que sale primero (FEFO). Si conoces el lote, escríbelo en el renglón.', 'warn');
    } else if (gs1.caducidad && gs1.caducidad < this.fechaSurtido()) {
      // HU30 CA4: un lote vencido no se entrega.
      this.mostrarMensaje(`El lote ${gs1.lote} venció el ${this.fecha(gs1.caducidad)}. No se puede entregar; apártalo para darlo de baja.`, 'error');
      this.limpiarCodigo();
      return;
    } else {
      this.mensaje.set('');
    }
    this.limpiarCodigo();

    // Se busca de qué medicamento es la caja, para no asignarla (ni descontarla) a otra clave.
    const gtin = gs1?.gtin ?? codigo;
    this.api.codigoMedicamento(gtin).subscribe({
      next: (c) => {
        if (!this.claves().some((item) => item.clave === c.clave)) {
          return this.mostrarMensaje(`Esta caja es de ${c.clave} (${c.nombre}) y no está en la receta. Revisa que sea el medicamento correcto`
            + ' o, si el médico escribió otra terminación, usa "Cambiar clave".', 'error');
        }
        this.agregarCajaEscaneada(codigo, gtin, gs1, c.clave);
      },
      error: (e: HttpErrorResponse) => {
        if (e.status !== 404) return this.mostrarMensaje('No se pudo consultar el código. Vuelve a escanear la caja.', 'error');
        this.agregarCajaEscaneada(codigo, gtin, gs1, null);
      },
    });
  }

  private agregarCajaEscaneada(codigo: string, gtin: string, gs1: ReturnType<typeof leerGs1>, claveDelCodigo: string | null): void {
    // Código conocido: va a su clave. Desconocido y una sola clave pendiente: se le asigna a esa. Cuenta lo que falta, hasta una caja.
    const pendientes = this.resumen().filter((item) => item.estado !== 'COMPLETA' && item.estado !== 'NO_DISPENSADA');
    const clave = claveDelCodigo ?? (pendientes.length === 1 ? pendientes[0].clave : '');
    if (clave && this.bloqueadaPorRepetida(clave)) return;
    this.cajas.update((lista) => [
      ...lista,
      {
        id: this.siguienteId++,
        codigo,
        gtin,
        lote: gs1?.lote ?? '',
        caducidad: gs1?.caducidad ?? '',
        clave,
        piezas: clave ? this.piezasDeCaja(clave) : 0,
        claveDelCodigo,
      },
    ]);
  }

  // Como en Hospitalización: si la caja no trae código de barras, se agrega la clave a mano y el lote sale por FEFO.
  entregarSinEscanear(clave: string): void {
    if (this.bloqueadaPorRepetida(clave)) return;
    // Sin piezas puestas: el despachador escribe lo que dio. Se le lleva a la caja del paso 2 con el cursor listo.
    const id = this.siguienteId++;
    this.cajas.update((lista) => [
      ...lista,
      { id, codigo: '', gtin: 'Sin escanear', lote: '', caducidad: '', clave, piezas: 0 },
    ]);
    setTimeout(() => {
      const campo = document.getElementById(this.idPiezas(id)) as HTMLInputElement | null;
      campo?.scrollIntoView({ behavior: 'smooth', block: 'center' });
      campo?.focus({ preventScroll: true });
    });
  }

  idPiezas(id: number): string {
    return `piezas-caja-${id}`;
  }

  codigoDesdeCamara(codigo: string): void {
    this.camaraAbierta.set(false);
    this.codigoEscaneado = codigo;
    this.escanear();
  }

  actualizarCaja(id: number, cambios: Partial<CajaEscaneada>): void {
    // Al elegir de qué clave es la caja, se ponen sus piezas (si todavía no tenía).
    const caja = this.cajas().find((c) => c.id === id);
    if (cambios.clave && this.bloqueadaPorRepetida(cambios.clave)) return;
    if (cambios.clave && caja?.claveDelCodigo && cambios.clave !== caja.claveDelCodigo) {
      return this.mostrarMensaje(`Esa caja es de ${caja.claveDelCodigo}: no se puede poner en ${cambios.clave}.`, 'error');
    }
    if (cambios.clave && caja && !caja.piezas && cambios.piezas === undefined) cambios = { ...cambios, piezas: this.piezasDeCaja(cambios.clave) };
    this.cajas.update((lista) => lista.map((c) => (c.id === id ? { ...c, ...cambios } : c)));
  }

  /** Una caja cuenta lo que falta de esa clave, hasta una caja completa (al menos 1). */
  private piezasDeCaja(clave: string): number {
    const pendiente = this.resumen().find((item) => item.clave === clave)?.pendiente ?? 0;
    return Math.max(1, Math.min(this.catalogo.piezasPorCaja(clave), pendiente || this.catalogo.piezasPorCaja(clave)));
  }

  quitarCaja(id: number): void {
    this.descartarBorrador(id);
    this.cajas.update((lista) => lista.filter((caja) => caja.id !== id));
  }

  // ---------- Piezas de una caja: se escriben y se guardan con Enter o ✔ (también al salir del campo) ----------

  /** Lo escrito en cada caja que todavía no se guarda. */
  readonly borradorPiezas = signal<Record<number, number | null>>({});
  /** Caja que se acaba de guardar: muestra "✔ Guardado" un momento. */
  readonly piezasGuardadas = signal<number | null>(null);
  private avisoGuardado?: ReturnType<typeof setTimeout>;

  piezasEnCampo(caja: CajaEscaneada): number | null {
    const borrador = this.borradorPiezas();
    return caja.id in borrador ? borrador[caja.id] : caja.piezas || null;
  }

  conBorrador(caja: CajaEscaneada): boolean {
    const borrador = this.borradorPiezas();
    return caja.id in borrador && (borrador[caja.id] ?? 0) !== caja.piezas;
  }

  escribirPiezas(id: number, piezas: number | null): void {
    this.borradorPiezas.update((b) => ({ ...b, [id]: piezas }));
  }

  /** Enter o ✔: guarda las piezas, avisa y regresa al escáner para la siguiente caja. */
  guardarPiezas(caja: CajaEscaneada, volverAlEscaner = true): void {
    const borrador = this.borradorPiezas();
    if (caja.id in borrador) {
      const piezas = borrador[caja.id];
      this.descartarBorrador(caja.id);
      if (piezas && piezas > 0) this.actualizarCaja(caja.id, { piezas });
    }
    this.piezasGuardadas.set(caja.id);
    clearTimeout(this.avisoGuardado);
    this.avisoGuardado = setTimeout(() => this.piezasGuardadas.set(null), 2000);
    if (volverAlEscaner) this.campoCodigo()?.nativeElement.focus();
  }

  /** Al salir del campo (por ejemplo, para tocar Confirmar entrega) también se guarda lo escrito. */
  salirDePiezas(caja: CajaEscaneada, evento: FocusEvent): void {
    const dentro = (evento.currentTarget as HTMLElement).contains(evento.relatedTarget as Node | null);
    if (!dentro && this.conBorrador(caja)) this.guardarPiezas(caja, false);
  }

  private descartarBorrador(id: number): void {
    this.borradorPiezas.update((b) => {
      const { [id]: _, ...resto } = b;
      return resto;
    });
  }

  // HU28: guarda la entrega. El backend asigna los lotes, descuenta el inventario y deja la
  // receta surtida, parcial o no dispensada.
  confirmar(): void {
    const paciente = this.paciente();
    if (!paciente || this.faltantes().length || this.guardando()) return;
    const menos = this.noCoinciden();
    if (menos.length && !confirm('No estás poniendo lo que pide la receta:\n'
      + menos.map((i) => `· ${i.clave} ${i.medicamento}: pide ${i.indicada} y pusiste ${i.entregada}`).join('\n')
      + '\n\n¿Es correcto? "Cancelar" para corregir las piezas; "Aceptar" si de verdad se entrega así (queda parcial).')) return;
    this.guardando.set(true);
    const pestana = pestanaParaImprimir();
    const completando = !!this.recetaExistente();
    this.enviarEntrega(pestana, {
        folioReceta: this.folioReceta().trim(),
        paciente: completando ? undefined : paciente,
        claves: this.claves()
          // Al completar una receta solo van las claves que se marcan o que llevan motivo de entrega parcial.
          .filter((item) => !completando || item.agregada || item.noDispensada || !!item.motivo.trim())
          .map((item) => ({
            clave: item.clave,
            piezasIndicadas: completando && !item.agregada ? undefined : item.indicada,
            noDispensada: item.noDispensada,
            motivo: item.motivo.trim() || undefined,
          })),
        cajas: this.cajas().map((caja) => ({ clave: caja.clave, lote: caja.lote.trim() || undefined, piezas: caja.piezas, codigo: caja.codigo ? caja.gtin : undefined })),
        justificacionRepetida: this.previasDeLaEntrega().length ? this.justificacionRepetida().trim() : undefined,
        justificacionDosMeses: this.resumen().filter((item) => item.masDeDosMeses)
          .map((item) => `${item.clave} (${item.entregada} pz, 2 meses = ${item.piezasDosMeses}): ${item.justificacionDosMeses?.trim() || 'sin motivo'}`).join('; ') || undefined,
        correccionIndicada: completando ? undefined : this.claves().filter((item) => item.indicadaReceta != null)
          .map((item) => `${item.clave}: receta ${item.indicadaReceta} pz, se corrigió a ${item.indicada} pz: ${item.motivoCorreccion?.trim() || 'sin motivo'}`).join('; ') || undefined,
        fecha: this.fechaSurtido(),
        quitadas: this.quitadas().length ? this.quitadas() : undefined,
      });
  }

  private enviarEntrega(pestana: Window | null, solicitud: EntregaRequest): void {
    this.api
      .registrarEntrega(solicitud)
      .subscribe({
        next: (resultado) => {
          this.guardando.set(false);
          const lotes = resultado.partidas.map((p) => `${p.lote} (${p.entregada} pzs)`).join(', ');
          const estado = resultado.receta.estado === 'PARCIAL' && recetaPorPeriodos(resultado.receta)
            ? 'por periodos (lo que falta se entrega en los siguientes periodos, según la indicación médica)'
            : { SURTIDA: 'surtida', PARCIAL: 'parcial', NO_DISPENSADA: 'no dispensada' }[resultado.receta.estado];
          this.limpiarTodo();
          this.ultimaEntrega.set(resultado.id);
          // Al terminar la entrega sale su hoja de baja, como en Hospitalización (el botón queda por si el navegador la bloquea).
          if (resultado.id) abrirHojaBaja({ id: resultado.id }, pestana);
          else pestana?.close();
          this.mostrarMensaje(
            `${resultado.folio ? 'Entrega ' + resultado.folio + ' guardada' : 'Receta guardada'}. Receta ${resultado.receta.folio}: ${estado}.` +
              (lotes ? ` Lotes entregados: ${lotes}.` : ''),
            'info',
          );
        },
        error: (error) => {
          const mensaje = mensajeDeError(error, 'No se pudo guardar la entrega.');
          // Se canceló en Devoluciones (por ejemplo, se capturaron 59 y eran 60): se puede reabrir y surtir.
          if (error?.status === 409 && mensaje.startsWith('RECETA CANCELADA') && !solicitud.reabrirCancelada
              && confirm(`${mensaje.replace('RECETA CANCELADA: l', 'L')}\n\n¿Reabrir la receta y guardar esta entrega?`)) {
            this.enviarEntrega(pestana, { ...solicitud, reabrirCancelada: true });
            return;
          }
          this.guardando.set(false);
          pestana?.close();
          this.mostrarMensaje(mensaje, 'error');
        },
      });
  }

  imprimirHojaBaja(entrega: number): void {
    abrirHojaBaja({ id: entrega });
  }

  limpiarTodo(): void {
    this.verTodasClaves.set(false);
    this.ultimaEntrega.set(null);
    this.fechaSurtido.set(this.hoySurtido);
    this.recetaExistente.set(null);
    this.recetasIntelisis.set([]);
    this.fefo.set({});
    this.busquedaPaciente.set('');
    this.paciente.set(null);
    this.coincidencias.set([]);
    this.folioReceta.set('');
    this.medicoReceta.set('');
    this.avisoPaciente.set('');
    this.justificacionRepetida.set('');
    this.permitirRepetida.set(false);
    this.porCompletar.set(null);
    this.cerrandoAntes.set(null);
    this.motivoCierre.set('');
    this.loQueFalto.set({ noGuardadas: [], sinClave: [] });
    this.claves.set([]);
    this.porQuitar.set(null);
    this.quitadas.set([]);
    this.noGuardadas.set([]);
    this.sinClave.set([]);
    this.sugerenciasClave.set({});
    this.cajas.set([]);
    this.elegida.set(null);
    this.cantidadIndicada = 0;
    this.mensaje.set('');
  }

  fechaHora(valor: string): string {
    return new Date(valor).toLocaleString('es-MX', { dateStyle: 'short', timeStyle: 'short' });
  }

  fecha(valor: string): string {
    if (!valor) return '—';
    const [anio, mes, dia] = valor.split('-');
    return `${dia}/${mes}/${anio}`;
  }

  private hoy(): string {
    const ahora = new Date();
    return `${ahora.getFullYear()}-${String(ahora.getMonth() + 1).padStart(2, '0')}-${String(ahora.getDate()).padStart(2, '0')}`;
  }

  private limpiarCodigo(): void {
    this.codigoEscaneado = '';
    this.campoCodigo()?.nativeElement.focus();
  }

  private mostrarMensaje(texto: string, tipo: 'info' | 'error' | 'warn'): void {
    this.mensaje.set(texto);
    this.tipoMensaje.set(tipo);
  }
}
