import { Component, DestroyRef, computed, effect, inject, signal, untracked } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { DatePipe } from '@angular/common';
import { ROL_ETIQUETA, Session } from '../../../auth/session';
import { Topbar } from '../../../shared/topbar/topbar';
import { Sidebar } from '../../../shared/sidebar/sidebar';
import { EscanerCamara } from '../../../shared/escaner-camara/escaner-camara';
import { MarcaSeguridad } from '../../../shared/marca-seguridad/marca-seguridad';
import { SeguridadMedicamentos } from '../../../shared/seguridad-medicamentos';
import { mensajeDeError } from '../../../almacen/almacen-api';
import { EntregaPrevia, FarmaciaApi, LoteFarmacia, Paciente } from '../../farmacia-api';
import { forkJoin, of } from 'rxjs';
import { catchError, map } from 'rxjs/operators';
import { FARMACIA_MENU } from '../../farmacia-nav';
import {
  CajaQuirofano, CajasQuirofano, GuiaReposicion, MESES_CAMBIAR_LOTE_CAJA, ExtraQuirofano, MedicoIntelisis, PacienteReciente, RenglonCaja, ValeCaja, TURNOS, Turno, UsoCaja,
  alertaLote, colorDeCaja, lotesEnRiesgo,
} from '../cajas-quirofano';
import { datosVale, descargarValeExcel, descargarValePdf } from '../vale-documento';
import { cargarLogo } from '../../../almacen/despacho/salidas-registradas/comprobante-salidas';
import { diaLocal } from '../../../shared/fechas';
import { coincide, coincideClave } from '../../../shared/buscar';

// Renglón de lo utilizado en la cirugía (columna "Utilizado" del vale).
interface Uso extends UsoCaja {
  id: number;
}

// Borrador de lo capturado por caja (en el navegador, por usuario): si se recarga, se apaga la computadora o se cierra
// la sesión por inactividad, al volver a abrir la caja sigue como estaba. Se borra al terminar (recibir o entregar).
interface BorradorCaja {
  valeId: number | null;
  guardado: string;
  regreso: Record<string, Marcado>;
  noFueAPaciente: Record<string, boolean>;
  motivoFaltante: string;
  usos: Uso[];
  justificacion: string;
  usoExpediente: string;
  usoNombre: string;
  turno: Turno | '';
  sala: string;
  medico: string;
  medicoUsuario: string | null;
}
interface Borradores {
  ultima: string | null;
  cajas: Record<string, BorradorCaja>;
}
const DIAS_BORRADOR = 2;

// Cuando Farmacia no sabe a qué paciente se aplicó lo de la caja.
const PACIENTE_NO_IDENTIFICADO = { expediente: 'NO-IDENTIFICADO', nombre: 'PACIENTE NO IDENTIFICADO' };

// Lo marcado en el checklist: 'todo' (regresó todo lo que salió), las piezas que regresaron o null (sin revisar).
type Marcado = number | 'todo' | null;

/** Llave del checklist: cada lote de cada clave se revisa por separado. */
function llave(clave: string, lote: string | null): string {
  return `${clave}|${lote ?? ''}`;
}

/** Los lotes con que salió la clave; sin lotes (no debería pasar) se revisa la clave completa. */
function lotesDe(r: RenglonCaja): { lote: string | null; caducidad: string | null; piezas: number }[] {
  return r.lotes.length ? r.lotes.map((l) => ({ lote: l.lote, caducidad: l.caducidad, piezas: l.piezas })) : [{ lote: null, caducidad: null, piezas: r.tiene }];
}

function escaparHtml(texto: string): string {
  return texto.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
}

// Farmacia · Cajas de anestesia: todo se hace escaneando el código de la caja.
// 1) Reponer: SICOMED dice qué tomar de cada medicamento, de qué lote (el que caduca primero) y de
//    qué estante; se mete físicamente y se confirma todo junto, sin escanear (las ampolletas y frascos
//    sueltos no traen código). 2) Entregar: vale del turno con el médico anestesiólogo. 3) Recibir:
//    checklist de lo que regresó (por lote); solo lo que no regresó se da de baja, por paciente con
//    su justificación, y lo que regresó se queda en la caja.
@Component({
  selector: 'app-operacion-caja',
  imports: [FormsModule, RouterLink, DatePipe, Topbar, Sidebar, EscanerCamara, MarcaSeguridad],
  templateUrl: './operacion-caja.html',
  styleUrls: ['../../panel-farmacia/panel-farmacia.css', '../../farmacia-comun.css', '../cajas-quirofano.css'],
})
export class OperacionCaja {
  protected readonly session = inject(Session);
  protected readonly rolEtiqueta = ROL_ETIQUETA;
  readonly items = FARMACIA_MENU;
  readonly turnos = TURNOS;
  protected readonly cajas = inject(CajasQuirofano);
  private readonly api = inject(FarmaciaApi);
  private readonly seguridad = inject(SeguridadMedicamentos);

  readonly mensaje = signal('');
  readonly tipoMensaje = signal<'info' | 'error' | 'warn'>('info');
  readonly ocupado = signal(false);

  // ---------- Caja ----------
  codigoCaja = '';
  readonly camaraCaja = signal(false);
  readonly caja = signal<CajaQuirofano | null>(null);
  readonly renglones = computed(() => this.caja()?.renglones ?? []);
  readonly hayLotes = computed(() => this.renglones().some((r) => r.lotes.length > 0));
  // Lotes de la caja vencidos o por caducar (las cajas pasan tiempo armadas).
  readonly riesgo = computed(() => {
    const caja = this.caja();
    return caja ? lotesEnRiesgo(caja) : [];
  });
  readonly riesgoVencido = computed(() => this.riesgo().some((l) => l.alerta === 'VENCIDO'));
  readonly alerta = alertaLote;
  readonly mesesCambio = MESES_CAMBIAR_LOTE_CAJA;

  // ---------- Reponer ----------
  readonly guia = signal<GuiaReposicion | null>(null);
  readonly cargandoGuia = signal(false);
  readonly sinExistenciaTexto = computed(() => (this.guia()?.sinExistencia ?? []).map((s) => `${s.clave} (faltan ${s.faltan})`).join(', '));

  // ---------- Regresar al estante ----------
  readonly sacarClave = signal('');
  readonly sacarLote = signal('');
  readonly sacarPiezas = signal<number | null>(null);
  readonly sacarMotivo = signal('');
  // Lo último que se regresó al estante (para poder deshacerlo mientras sea lo último que se le hizo a la caja).
  readonly ultimoSacado = signal<{ codigo: string; clave: string; lote: string; piezas: number } | null>(null);
  readonly motivosSacar = ['Lote por caducar', 'Lote vencido', 'Se metió de más', 'Cambio de lote'];
  readonly lotesParaSacar = computed(() => this.renglones().find((r) => r.clave === this.sacarClave())?.lotes ?? []);

  /** Barra de pasos de la caja abierta: escanear → reponer → entregar → recibir. */
  readonly pasosCaja = computed(() => {
    const c = this.caja();
    const lista = [
      { n: 1, titulo: 'Escanear', hecho: !!c },
      { n: 2, titulo: 'Reponer', hecho: c?.estado === 'COMPLETA' || c?.estado === 'ENTREGADA' },
      { n: 3, titulo: 'Entregar', hecho: c?.estado === 'ENTREGADA' },
      { n: 4, titulo: 'Recibir', hecho: false },
    ];
    const actual = lista.find((p) => !p.hecho)?.n ?? 4;
    return lista.map((p) => ({ ...p, actual: p.n === actual }));
  });

  // ---------- Entregar ----------
  readonly turno = signal<Turno | ''>('');
  readonly sala = signal('');
  readonly medico = signal('');
  // Usuario de Intelisis del médico si se eligió de la lista (anestesiólogos primero).
  readonly medicoUsuario = signal<string | null>(null);
  readonly medicosSugeridos = signal<MedicoIntelisis[]>([]);
  // Lista para elegir (anestesiólogos de Intelisis y los que ya recibieron cajas); "Otro" deja escribirlo.
  readonly anestesiologos = signal<MedicoIntelisis[]>([]);
  readonly medicoOtro = signal(false);
  /** Lo elegido en la lista (llave = usuario de Intelisis o el nombre), '' si nada, '__otro' si se escribe. */
  readonly medicoElegido = computed(() => {
    if (this.medicoOtro()) return '__otro';
    const nombre = this.medico().trim();
    if (!nombre) return '';
    const m = this.anestesiologos().find((x) => (this.medicoUsuario() && x.usuario === this.medicoUsuario()) || x.nombre === nombre);
    return m ? this.llaveMedico(m) : '__otro';
  });
  readonly revisado = signal(false);
  // Por qué sale incompleta (obligatorio si le falta algo de su listado).
  readonly motivoIncompleta = signal('');

  // ---------- Recibir ----------
  readonly usos = signal<Uso[]>([]);
  private siguienteUso = 1;
  // Lo que se escribe para buscar al paciente (expediente o nombre) y, si hay varios, la lista para elegir.
  readonly usoBusqueda = signal('');
  readonly resultadosPaciente = signal<Paciente[]>([]);
  // Por qué no se encontró al paciente (junto al buscador) y, si Intelisis no responde, captura a mano.
  readonly avisoPaciente = signal('');
  // Por qué no se pudo agregar un medicamento al paciente (junto al botón Agregar).
  readonly avisoUso = signal('');
  // Medicamento por medicamento: solo si algo fue a otro paciente (lo normal es "todo a este paciente").
  readonly porUno = signal(false);
  readonly aMano = signal(false);
  readonly manoExpediente = signal('');
  readonly manoNombre = signal('');
  readonly usoExpediente = signal('');
  readonly usoNombre = signal('');
  readonly usoClave = signal('');
  readonly usoPiezas = signal<number | null>(null);
  readonly buscandoPaciente = signal(false);
  readonly justificacion = signal('');
  // Checklist de devolución, por lote de cada clave (llave clave|lote).
  readonly regreso = signal<Record<string, Marcado>>({});
  // Lo que no regresó y NO fue a un paciente (se rompió o se perdió): se da de baja como extravío con su motivo.
  readonly noFueAPaciente = signal<Record<string, boolean>>({});
  readonly motivoFaltante = signal('');
  // Pacientes que ya se registraron en otras cajas en las últimas 24 h (primero los de la misma sala): para elegir sin buscar.
  readonly pacientesRecientes = signal<PacienteReciente[]>([]);
  // Lo que ya se le dio a cada paciente asignado en las últimas 24 h (Hospitalización, Ventanilla, otra caja…): posible doble surtido.
  readonly previasPacientes = signal<(EntregaPrevia & { paciente: string })[]>([]);
  // Sugerencias sin los pacientes que ya tienen algo asignado en esta caja.
  readonly sugeridos = computed(() => {
    const ya = new Set(this.usos().map((u) => u.expediente.toUpperCase()));
    return this.pacientesRecientes().filter((p) => !ya.has(p.expediente.toUpperCase())).slice(0, 6);
  });
  // ---------- Medicamento temporal (fuera del listado de la caja) ----------
  // Ej. la anestesióloga pide un Sugammadex por teléfono: se lleva aparte, va pegado al vale (no a la caja) y
  // después se justifica con el paciente (baja QX) o regresa al estante. Puede quedar pendiente aunque la caja regrese.
  readonly extras = signal<ExtraQuirofano[]>([]);
  readonly extrasPendientes = computed(() => this.extras().filter((e) => e.pendiente));
  readonly extrasDeLaCaja = computed(() => {
    const c = this.caja();
    return c ? this.extras().filter((e) => e.caja === c.codigo && (e.pendiente || e.valeAbierto)) : [];
  });
  readonly agregandoExtra = signal(false);
  readonly existenciasExtra = signal<LoteFarmacia[]>([]);
  readonly extraBusqueda = signal('');
  readonly extraClave = signal('');
  readonly extraPiezas = signal<number | null>(1);
  readonly extraPedidoPor = signal('');
  // Medicamentos con existencia (sin vencer), uno por clave, que coinciden con lo que se escribe.
  // Reconoce la clave completa o en parte ("2103", "040.000.2103"), el nombre sin acentos y en cualquier orden, o el
  // código de barras de la caja escaneado.
  readonly extraOpciones = computed(() => {
    const texto = this.extraBusqueda().trim();
    if (texto.length < 2 || this.extraClave()) return [];
    const porClave = new Map<string, { clave: string; medicamento: string; piezas: number }>();
    for (const l of this.existenciasExtra()) {
      if (l.estado === 'VENCIDO' || l.piezas <= 0) continue;
      const porCodigo = (l.codigos ?? []).some((c) => c.toUpperCase() === texto.toUpperCase());
      if (!porCodigo && !coincideClave(l.clave, texto) && !coincide(l.medicamento, texto)) continue;
      const g = porClave.get(l.clave) ?? { clave: l.clave, medicamento: l.medicamento, piezas: 0 };
      g.piezas += l.piezas;
      porClave.set(l.clave, g);
    }
    return [...porClave.values()].slice(0, 8);
  });
  readonly extraElegido = computed(() => {
    const clave = this.extraClave();
    if (!clave) return null;
    const lotes = this.existenciasExtra().filter((l) => l.clave === clave && l.estado !== 'VENCIDO' && l.piezas > 0)
      .sort((a, b) => a.caducidad.localeCompare(b.caducidad));
    return lotes.length ? { clave, medicamento: lotes[0].medicamento, lote: lotes[0].lote, caducidad: lotes[0].caducidad, piezas: lotes.reduce((t, l) => t + l.piezas, 0) } : null;
  });

  cargarExtras(): void {
    this.cajas.extras().subscribe({ next: (l) => this.extras.set(l), error: () => this.extras.set([]) });
  }

  abrirAgregarExtra(): void {
    this.agregandoExtra.set(true);
    this.extraBusqueda.set('');
    this.extraClave.set('');
    this.extraPiezas.set(1);
    this.extraPedidoPor.set(this.caja()?.valeAbierto?.medico ?? '');
    this.api.existencias().subscribe({ next: (l) => this.existenciasExtra.set(l), error: () => this.existenciasExtra.set([]) });
  }

  elegirExtra(clave: string): void {
    this.extraClave.set(clave);
  }

  /** Enter (o el escáner): si solo hay un medicamento que coincide, se elige solo. */
  enterExtra(): void {
    const opciones = this.extraOpciones();
    if (opciones.length === 1) this.elegirExtra(opciones[0].clave);
  }

  guardarExtra(): void {
    const c = this.caja();
    const elegido = this.extraElegido();
    const piezas = this.extraPiezas();
    if (!c || this.ocupado()) return;
    if (!elegido) return this.mostrar('Elige el medicamento que se lleva.', 'error');
    if (!piezas || piezas <= 0) return this.mostrar('Escribe cuántas piezas se llevan.', 'error');
    if (piezas > elegido.piezas) return this.mostrar(`Solo hay ${elegido.piezas} piezas de ${elegido.clave} en Farmacia.`, 'error');
    this.ocupado.set(true);
    this.cajas.agregarExtra(c.codigo, elegido.clave, piezas, this.extraPedidoPor().trim()).subscribe({
      next: (e) => {
        this.ocupado.set(false);
        this.agregandoExtra.set(false);
        this.cargarExtras();
        this.mostrar(`Se agregó ${e.piezas} pz de ${e.clave} (lote ${e.lote}) al vale de ${e.caja}. Queda pendiente de justificar.`, 'info');
      },
      error: (e) => {
        this.ocupado.set(false);
        this.mostrar(mensajeDeError(e, 'No se pudo agregar el medicamento temporal.'), 'error');
      },
    });
  }

  // Justificar un temporal: piezas usadas (el resto regresa al estante), paciente y justificación.
  readonly resolviendo = signal<number | null>(null);
  readonly resUsadas = signal<number | null>(null);
  readonly resJustificacion = signal('');
  readonly resBusqueda = signal('');
  readonly resResultados = signal<Paciente[]>([]);
  readonly resPaciente = signal<{ expediente: string; nombre: string } | null>(null);
  readonly resAviso = signal('');
  readonly resBuscando = signal(false);

  abrirResolver(e: ExtraQuirofano): void {
    this.pestana.set('trabajo'); // el formulario para justificar está en la pestaña de trabajo
    this.resolviendo.set(e.id);
    this.resUsadas.set(e.piezas);
    this.resJustificacion.set('');
    this.resBusqueda.set('');
    this.resResultados.set([]);
    this.resPaciente.set(null);
    this.resAviso.set('');
    setTimeout(() => document.getElementById('extra-' + e.id)?.scrollIntoView({ behavior: 'smooth', block: 'center' }), 50);
  }

  buscarPacienteExtra(): void {
    const texto = this.resBusqueda().trim();
    this.resAviso.set('');
    if (!texto) return this.resAviso.set('Escribe el expediente o el nombre del paciente.');
    const porExpediente = /\d/.test(texto);
    this.resBuscando.set(true);
    this.api.buscarPacientes(porExpediente ? 'EXPEDIENTE' : 'NOMBRE', texto).subscribe({
      next: (lista) => {
        this.resBuscando.set(false);
        const con = lista.filter((p) => p.expediente);
        if (!con.length) return this.resAviso.set(`No se encontró "${texto}" en Intelisis.`);
        const exacto = porExpediente ? con.find((p) => p.expediente!.toUpperCase() === texto.toUpperCase()) : undefined;
        if (exacto || con.length === 1) return this.resPaciente.set({ expediente: (exacto ?? con[0]).expediente!, nombre: (exacto ?? con[0]).nombre });
        this.resResultados.set(con.slice(0, 8));
      },
      error: (err) => {
        this.resBuscando.set(false);
        this.resAviso.set(mensajeDeError(err, 'No se pudo consultar Intelisis.'));
      },
    });
  }

  elegirPacienteExtra(p: { expediente: string | null; nombre: string }): void {
    if (!p.expediente) return;
    this.resPaciente.set({ expediente: p.expediente, nombre: p.nombre });
    this.resResultados.set([]);
  }

  guardarResolver(e: ExtraQuirofano): void {
    const usadas = this.resUsadas() ?? 0;
    if (this.ocupado()) return;
    if (usadas < 0 || usadas > e.piezas) return this.resAviso.set(`Se llevaron ${e.piezas} pz: lo usado va de 0 a ${e.piezas}.`);
    const p = this.resPaciente();
    if (usadas > 0 && !p) return this.resAviso.set('Elige al paciente al que se le aplicó.');
    if (usadas > 0 && !this.resJustificacion().trim()) return this.resAviso.set('Escribe la justificación (ej. receta que hizo el médico).');
    this.ocupado.set(true);
    this.cajas.resolverExtra(e.id, {
      usadas, devueltas: e.piezas - usadas,
      expediente: usadas > 0 ? p!.expediente : undefined, nombre: usadas > 0 ? p!.nombre : undefined,
      justificacion: usadas > 0 ? this.resJustificacion().trim() : undefined,
    }).subscribe({
      next: (r) => {
        this.ocupado.set(false);
        this.resolviendo.set(null);
        this.cargarExtras();
        this.mostrar(`${r.clave} justificado: ${r.usadas ? r.usadas + ' pz a ' + r.paciente + ' (' + r.folioEntrega + ')' : ''}${r.usadas && r.devueltas ? ' · ' : ''}${r.devueltas ? r.devueltas + ' pz regresaron al estante' : ''}.`, 'info');
      },
      error: (err) => {
        this.ocupado.set(false);
        this.resAviso.set(mensajeDeError(err, 'No se pudo justificar.'));
      },
    });
  }

  /** Nombre del movimiento en palabras (CAMBIO_LISTADO → Cambio de listado). */
  accionTexto(accion: string): string {
    const nombres: Record<string, string> = {
      ALTA: 'Alta', ARMADO: 'Armado', REPOSICION: 'Reposición', ENTREGA: 'Entrega', DEVOLUCION: 'Devolución',
      CAMBIO_LISTADO: 'Cambio de listado', EXTRA: 'Medicamento temporal', EXTRA_JUSTIFICADO: 'Temporal justificado', SACADO: 'Regresó piezas al estante', SACADO_DESHECHO: 'Deshizo: volvieron a la caja', BAJA: 'Baja', REACTIVACION: 'Reactivación',
    };
    const t = accion.replace(/_/g, ' ').toLowerCase();
    return nombres[accion] ?? t.charAt(0).toUpperCase() + t.slice(1);
  }
  elegirReciente(p: PacienteReciente): void {
    this.elegirPaciente({ expediente: p.expediente, nombre: p.nombre, curp: null });
  }

  readonly resumenVale = computed(() =>
    this.renglones().map((r) => {
      const utilizado = this.usos().filter((u) => u.clave === r.clave).reduce((t, u) => t + u.piezas, 0);
      const devolucion = r.tiene - utilizado;
      // Cada lote se revisa aparte: así la baja sale del lote que de verdad se usó.
      const lotesChecklist = lotesDe(r).map((l) => {
        const marcado = this.regreso()[llave(r.clave, l.lote)] ?? null;
        // "Todo" = regresó todo lo que salió de ese lote.
        const regreso = marcado === 'todo' ? l.piezas : marcado;
        return { ...l, marcado, regreso, noRegreso: regreso === null ? null : l.piezas - regreso, excede: regreso !== null && regreso > l.piezas };
      });
      const marcado = lotesChecklist.every((l) => l.marcado !== null) ? 'revisado' : null;
      const regreso = marcado ? lotesChecklist.reduce((t, l) => t + (l.regreso ?? 0), 0) : null;
      const excede = lotesChecklist.some((l) => l.excede);
      // Lo que no regresó se aplicó a un paciente: falta decir a quién (salvo que se haya roto o perdido).
      const noRegreso = regreso === null ? 0 : Math.max(r.tiene - regreso, 0);
      const extravio = !!this.noFueAPaciente()[r.clave];
      const porAsignar = extravio ? 0 : Math.max(noRegreso - utilizado, 0);
      const faltante = extravio ? Math.max(noRegreso - utilizado, 0) : 0;
      // A quién se le aplicó (para decirlo en palabras en la columna "Qué pasó").
      const pacientes = [...new Set(this.usos().filter((u) => u.clave === r.clave).map((u) => u.nombre))];
      return { ...r, utilizado, devolucion, regreso, revisado: marcado !== null, noRegreso, porAsignar, extravio, faltante, lotesChecklist, excede, pacientes };
    }),
  );
  readonly hayFaltantes = computed(() => this.resumenVale().some((r) => r.faltante > 0));

  marcarCompleto(clave: string, lote: string | null, completo: boolean): void {
    this.regreso.update((r) => ({ ...r, [llave(clave, lote)]: completo ? 'todo' : null }));
  }

  escribirRegreso(clave: string, lote: string | null, valor: number | string | null): void {
    const n = valor === null || valor === '' ? null : Number(valor);
    this.regreso.update((r) => ({ ...r, [llave(clave, lote)]: n === null || !Number.isFinite(n) ? null : n }));
  }

  /** "Ninguna": no regresó nada de ese lote (se usó todo o se perdió). Otro clic lo desmarca. */
  marcarNinguna(clave: string, lote: string | null, ninguna: boolean): void {
    this.regreso.update((r) => ({ ...r, [llave(clave, lote)]: ninguna ? 0 : null }));
  }

  /** La caja regresó vacía: se usó todo. Luego se dice a qué paciente fue cada cosa. */
  marcarNadaRegreso(): void {
    this.regreso.set(Object.fromEntries(this.renglones().flatMap((r) => lotesDe(r).map((l) => [llave(r.clave, l.lote), 0]))));
  }

  marcarTodoCompleto(): void {
    this.regreso.set(Object.fromEntries(this.renglones().flatMap((r) => lotesDe(r).map((l) => [llave(r.clave, l.lote), 'todo' as const]))));
    this.noFueAPaciente.set({});
  }

  marcarNoFueAPaciente(clave: string, valor: boolean): void {
    this.noFueAPaciente.update((r) => ({ ...r, [clave]: valor }));
  }

  /** Para elegir el medicamento al registrar a qué paciente se le aplicó: primero lo que falta asignar. */
  readonly porAsignar = computed(() => this.resumenVale().filter((r) => r.porAsignar > 0));

  // Tablero: cajas en quirófano (por regresar) y las que regresaron hoy.
  readonly porRegresar = computed(() =>
    this.cajas.cajas().filter((c) => c.estado === 'ENTREGADA' && c.valeAbierto)
      .sort((a, b) => a.valeAbierto!.entregadoEn.localeCompare(b.valeAbierto!.entregadoEn)));

  // El vale vale durante la jornada del turno: si la caja sigue afuera después, se avisa en el tablero.
  // Horas que puede estar afuera según el turno con que salió (el turno más una hora de tolerancia).
  private static readonly HORAS_TURNO: Record<string, number> = { MATUTINO: 8, VESPERTINO: 8, NOCTURNO: 12, FIN_DE_SEMANA: 13 };
  // Se recalcula cada minuto para que el aviso salga aunque no se recargue la página.
  private readonly ahora = signal(Date.now());
  private readonly reloj = setInterval(() => this.ahora.set(Date.now()), 60_000);

  /** Horas que lleva afuera y si ya pasó su turno (null si no está afuera). */
  tiempoFuera(c: CajaQuirofano): { horas: number; vencida: boolean } | null {
    const v = c.valeAbierto;
    if (!v) return null;
    const horas = (this.ahora() - new Date(v.entregadoEn).getTime()) / 3_600_000;
    return { horas, vencida: horas > (OperacionCaja.HORAS_TURNO[v.turno] ?? 8) };
  }

  readonly vencidas = computed(() => this.porRegresar().filter((c) => this.tiempoFuera(c)?.vencida).length);

  textoHoras(horas: number): string {
    if (horas < 1) return `${Math.max(1, Math.round(horas * 60))} min`;
    if (horas < 48) return `${Math.floor(horas)} h`;
    return `${Math.floor(horas / 24)} días`;
  }
  readonly regresaronHoy = computed(() =>
    this.cajas.cajas().map((c) => ({ caja: c, vale: c.vales.find((v) => v.recibidoEn?.startsWith(this.hoy)) }))
      .filter((x) => x.vale && x.caja.estado !== 'ENTREGADA'));

  // Historial: los vales que regresaron el día elegido (de todas las cajas), con lo surtido, lo usado por paciente,
  // la devolución y los temporales. Se ve sin abrir la caja. Cada caja trae sus últimos vales.
  /** Pestaña visible: lo del momento (escanear, entregar, recibir) o los vales que ya regresaron. */
  readonly pestana = signal<'trabajo' | 'vales'>('trabajo');
  readonly diaVales = signal(diaLocal());
  readonly valeAbiertoHistorial = signal<number | null>(null);
  readonly valesDelDia = computed(() => {
    const dia = this.diaVales();
    return this.cajas.cajas()
      .flatMap((c) => c.vales.filter((v) => v.recibidoEn?.startsWith(dia)).map((v) => {
        const usadas = v.partidas.reduce((t, p) => t + p.utilizado, 0);
        const surtidas = v.partidas.reduce((t, p) => t + p.surtido, 0);
        const extras = v.extras ?? [];
        return { caja: c, vale: v, usadas, surtidas, extras, porJustificar: extras.filter((e) => e.pendiente).length,
          pacientes: [...new Set(v.usos.map((u) => u.nombre))] };
      }))
      .sort((a, b) => b.vale.recibidoEn!.localeCompare(a.vale.recibidoEn!));
  });

  hoyTexto(): string {
    return diaLocal();
  }

  verValeHistorial(id: number): void {
    this.valeAbiertoHistorial.update((actual) => (actual === id ? null : id));
  }

  /** Pacientes que usaron esa clave en el vale ("2 a JUAN PÉREZ · 1 a …"). */
  usosDeClave(v: ValeCaja, clave: string): string {
    return v.usos.filter((u) => u.clave === clave).map((u) => `${u.piezas} a ${u.nombre}`).join(' · ');
  }

  imprimirValeDe(codigo: string, valeId: number): void {
    window.open(`/farmacia/quirofano/vale?${new URLSearchParams({ caja: codigo, vale: String(valeId) })}`, '_blank');
  }

  async valePdfDe(caja: CajaQuirofano, vale: ValeCaja): Promise<void> {
    descargarValePdf(datosVale(caja, vale), await cargarLogo());
  }

  valeExcelDe(caja: CajaQuirofano, vale: ValeCaja): void {
    descargarValeExcel(datosVale(caja, vale));
  }

  abrirDevolucion(codigo: string): void {
    this.codigoCaja = codigo;
    this.escanearCaja();
    setTimeout(() => document.getElementById('recibir-caja')?.scrollIntoView({ behavior: 'smooth', block: 'start' }), 600);
  }
  readonly faltanParaRecibir = computed(() => {
    const faltan: string[] = [];
    if (this.resumenVale().some((r) => r.devolucion < 0)) faltan.push('corregir lo utilizado (es más de lo que salió)');
    const sinRevisar = this.resumenVale().filter((r) => !r.revisado).length;
    if (sinRevisar) faltan.push(`revisar en el checklist ${sinRevisar} medicamento(s)`);
    if (this.resumenVale().some((r) => r.excede)) faltan.push('corregir lo que regresó (es más de lo que salió)');
    if (this.resumenVale().some((r) => r.regreso !== null && r.utilizado > r.noRegreso)) faltan.push('corregir lo utilizado (es más de lo que no regresó)');
    const sinPaciente = this.porAsignar();
    if (sinPaciente.length) faltan.push(`decir a qué paciente se aplicó: ${sinPaciente.map((r) => `${r.porAsignar} de ${r.clave}`).join(', ')}`);
    if (this.hayFaltantes() && !this.motivoFaltante().trim()) faltan.push('qué pasó con lo que se rompió o se perdió');
    if (this.usos().length && !this.justificacion().trim()) faltan.push('la justificación');
    return faltan;
  });

  private readonly hoy = diaLocal();

  // Cuándo se guardó lo que se recuperó (para el aviso); null si no se recuperó nada.
  readonly recuperado = signal<string | null>(null);
  // Mientras se vuelve a abrir la última caja no se guarda nada (para no pisar el borrador).
  private readonly restaurando = signal(true);

  constructor() {
    inject(DestroyRef).onDestroy(() => clearInterval(this.reloj));
    this.seguridad.cargar();
    this.cajas.anestesiologos().subscribe({ next: (lista) => this.anestesiologos.set(lista), error: () => this.anestesiologos.set([]) });
    this.cargarExtras();

    // Al abrir una caja que está en quirófano: los pacientes operados hace poco, primero los de su sala.
    effect(() => {
      const c = this.caja();
      // Sin caja en quirófano abierta, igual se cargan (sirven para justificar los temporales).
      const sala = c?.estado === 'ENTREGADA' ? c.valeAbierto?.sala ?? '' : '';
      untracked(() => {
        this.cajas.pacientesRecientes(sala).subscribe({ next: (l) => this.pacientesRecientes.set(l), error: () => this.pacientesRecientes.set([]) });
      });
    });

    // Doble surtido: si al paciente ya se le dio lo mismo hoy en otra área (o en otra caja), se avisa antes de recibir.
    effect(() => {
      const porPaciente = new Map<string, { nombre: string; claves: Set<string> }>();
      for (const u of this.usos()) {
        if (u.expediente === PACIENTE_NO_IDENTIFICADO.expediente) continue;
        const g = porPaciente.get(u.expediente.toUpperCase()) ?? { nombre: u.nombre, claves: new Set<string>() };
        g.claves.add(u.clave);
        porPaciente.set(u.expediente.toUpperCase(), g);
      }
      untracked(() => {
        if (!porPaciente.size) return this.previasPacientes.set([]);
        const desde = Date.now() - 24 * 3600_000;
        forkJoin([...porPaciente].map(([exp, g]) => this.api.entregasPrevias(exp, [...g.claves]).pipe(
          map((l) => l.filter((p) => new Date(p.fecha).getTime() >= desde).map((p) => ({ ...p, paciente: g.nombre }))),
          catchError(() => of([])),
        ))).subscribe((listas) => this.previasPacientes.set(listas.flat()));
      });
    });
    this.cajas.cargar().subscribe({ error: () => undefined });

    // Si quedó una caja a medias, se vuelve a abrir sola con lo que se llevaba capturado.
    const ultima = this.leerBorradores().ultima;
    if (ultima) {
      this.cajas.detalle(ultima).subscribe({
        next: (caja) => {
          this.abrir(caja);
          this.restaurando.set(false);
        },
        error: () => this.restaurando.set(false),
      });
    } else {
      this.restaurando.set(false);
    }

    // Cada cambio se guarda en el navegador; al terminar (no queda nada capturado) se borra.
    effect(() => {
      const caja = this.caja();
      if (this.restaurando() || !caja) return;
      const actual = this.borradorActual(caja);
      const borradores = this.leerBorradores();
      if (OperacionCaja.tieneAlgo(actual)) {
        borradores.cajas[caja.codigo] = actual;
        borradores.ultima = caja.codigo;
      } else {
        delete borradores.cajas[caja.codigo];
        if (borradores.ultima === caja.codigo) borradores.ultima = null;
      }
      this.escribirBorradores(borradores);
    });
  }

  // ---------- Caja ----------
  protected readonly colorDeCaja = colorDeCaja;

  escanearCaja(): void {
    const codigo = this.codigoCaja.trim().toUpperCase();
    if (!codigo) return this.mostrar('Escanea la caja o escribe su código (ej. QUIRO1).', 'error');
    this.pestana.set('trabajo'); // la caja abierta se trabaja en la primera pestaña
    this.ocupado.set(true);
    this.cajas.detalle(codigo).subscribe({
      next: (caja) => {
        this.ocupado.set(false);
        this.codigoCaja = '';
        this.abrir(caja);
        this.mensaje.set('');
      },
      error: (e) => {
        this.ocupado.set(false);
        this.mostrar(mensajeDeError(e, 'No se encontró la caja.'), 'error');
      },
    });
  }

  cajaDesdeCamara(codigo: string): void {
    this.camaraCaja.set(false);
    this.codigoCaja = codigo;
    this.escanearCaja();
  }

  private abrir(caja: CajaQuirofano): void {
    this.caja.set(caja);
    this.turno.set('');
    this.sala.set(caja.servicio);
    this.medico.set('');
    this.revisado.set(false);
    this.motivoIncompleta.set('');
    this.usos.set([]);
    this.justificacion.set('');
    this.medicoUsuario.set(null);
    this.medicosSugeridos.set([]);
    this.medicoOtro.set(false);
    this.regreso.set({});
    this.noFueAPaciente.set({});
    this.motivoFaltante.set('');
    this.porUno.set(false);
    this.avisoUso.set('');
    this.otroPaciente();
    this.restaurarBorrador(caja);
    this.cargarGuia();
  }

  // ---------- Borrador: lo capturado no se pierde al recargar, apagarse la compu o cerrarse la sesión ----------
  private claveBorrador(): string | null {
    const usuario = this.session.usuarioActual()?.nombreUsuario;
    return usuario ? `hraeo.borrador.cajas-quirofano.${usuario}` : null;
  }

  private leerBorradores(): Borradores {
    const clave = this.claveBorrador();
    if (!clave) return { ultima: null, cajas: {} };
    try {
      const guardado = JSON.parse(localStorage.getItem(clave) ?? 'null') as Borradores | null;
      if (!guardado?.cajas) return { ultima: null, cajas: {} };
      // Lo de hace más de 2 días ya no sirve.
      const limite = Date.now() - DIAS_BORRADOR * 24 * 60 * 60 * 1000;
      const cajas = Object.fromEntries(Object.entries(guardado.cajas).filter(([, b]) => Date.parse(b.guardado) >= limite));
      return { ultima: guardado.ultima && cajas[guardado.ultima] ? guardado.ultima : null, cajas };
    } catch {
      return { ultima: null, cajas: {} };
    }
  }

  private escribirBorradores(borradores: Borradores): void {
    const clave = this.claveBorrador();
    if (!clave) return;
    try {
      localStorage.setItem(clave, JSON.stringify(borradores));
    } catch {
      // Sin espacio o bloqueado: solo se pierde la recuperación, no lo que está en pantalla.
    }
  }

  /** Lo que se está capturando de la caja abierta (devolución o entrega). */
  private borradorActual(caja: CajaQuirofano): BorradorCaja {
    return {
      valeId: caja.valeAbierto?.id ?? null,
      guardado: new Date().toISOString(),
      regreso: this.regreso(),
      noFueAPaciente: this.noFueAPaciente(),
      motivoFaltante: this.motivoFaltante(),
      usos: this.usos(),
      justificacion: this.justificacion(),
      usoExpediente: this.usoExpediente(),
      usoNombre: this.usoNombre(),
      turno: this.turno(),
      sala: this.sala(),
      medico: this.medico(),
      medicoUsuario: this.medicoUsuario(),
    };
  }

  private static tieneAlgo(b: BorradorCaja): boolean {
    return Object.keys(b.regreso).length > 0 || b.usos.length > 0 || !!b.justificacion.trim() || !!b.usoNombre || !!b.motivoFaltante.trim()
      || !!b.turno || !!b.medico.trim();
  }

  /** Si de esta caja (y del mismo vale) había algo a medias, se vuelve a poner como estaba. */
  private restaurarBorrador(caja: CajaQuirofano): void {
    const b = this.leerBorradores().cajas[caja.codigo];
    this.recuperado.set(null);
    if (!b || b.valeId !== (caja.valeAbierto?.id ?? null) || !OperacionCaja.tieneAlgo(b)) return;
    this.regreso.set(b.regreso ?? {});
    this.noFueAPaciente.set(b.noFueAPaciente ?? {});
    this.motivoFaltante.set(b.motivoFaltante ?? '');
    this.usos.set(b.usos ?? []);
    this.siguienteUso = Math.max(0, ...this.usos().map((u) => u.id)) + 1;
    this.justificacion.set(b.justificacion ?? '');
    this.usoExpediente.set(b.usoExpediente ?? '');
    this.usoNombre.set(b.usoNombre ?? '');
    this.turno.set(b.turno ?? '');
    if (b.sala) this.sala.set(b.sala);
    this.medico.set(b.medico ?? '');
    this.medicoUsuario.set(b.medicoUsuario ?? null);
    this.recuperado.set(b.guardado);
  }

  /** "Empezar de cero": se borra lo guardado de esta caja y se limpia la pantalla. */
  descartarBorrador(): void {
    const caja = this.caja();
    if (!caja) return;
    const borradores = this.leerBorradores();
    delete borradores.cajas[caja.codigo];
    this.escribirBorradores(borradores);
    this.abrir(caja);
  }

  // ---------- Reponer ----------
  /** Qué tomar del estante (lote que caduca primero y su estante); solo si la caja está en Farmacia y le falta algo. */
  cargarGuia(): void {
    const caja = this.caja();
    this.guia.set(null);
    if (!caja || caja.estado !== 'INCOMPLETA') return;
    this.cargandoGuia.set(true);
    this.cajas.guiaReposicion(caja.codigo).subscribe({
      next: (guia) => {
        this.cargandoGuia.set(false);
        if (this.caja()?.codigo === caja.codigo) this.guia.set(guia);
      },
      error: (e) => {
        this.cargandoGuia.set(false);
        this.mostrar(mensajeDeError(e, 'No se pudo cargar qué meter a la caja.'), 'error');
      },
    });
  }

  /** Registra exactamente lo de la guía (Farmacia ya lo metió físicamente en la caja). */
  reponer(): void {
    const caja = this.caja();
    const guia = this.guia();
    if (!caja || !guia?.pasos.length || this.ocupado()) return;
    this.ocupado.set(true);
    this.cajas.reponer(caja.codigo, guia.pasos.map(({ clave, lote, piezas }) => ({ clave, lote, piezas }))).subscribe({
      next: (actualizada) => {
        this.ocupado.set(false);
        this.caja.set(actualizada);
        this.cargarGuia();
        this.mostrar(actualizada.piezasFaltantes
          ? `Listo. A la caja le siguen faltando ${actualizada.piezasFaltantes} piezas sin existencia en Farmacia.`
          : 'La caja quedó completa: ya se puede entregar.', actualizada.piezasFaltantes ? 'warn' : 'info');
      },
      error: (e) => {
        this.ocupado.set(false);
        this.cargarGuia();
        this.mostrar(mensajeDeError(e, 'No se pudo reponer la caja.'), 'error');
      },
    });
  }

  /** Hoja para llevar al estante: qué tomar, de qué lote y de dónde. */
  imprimirGuia(): void {
    const caja = this.caja();
    const guia = this.guia();
    if (!caja || !guia) return;
    const fecha = (iso: string) => iso.split('-').reverse().join('/');
    const filas = guia.pasos.map((p) => `<tr><td>${escaparHtml(p.clave)}</td><td>${escaparHtml(p.medicamento)}</td><td class="n">${p.piezas}</td>`
      + `<td>${escaparHtml(p.lote)}</td><td>${fecha(p.caducidad)}</td><td>${escaparHtml(p.ubicacion ?? 'sin estante registrado')}</td><td class="ok"></td></tr>`).join('');
    const sin = guia.sinExistencia.length
      ? `<p><strong>Sin existencia en Farmacia:</strong> ${guia.sinExistencia.map((s) => `${escaparHtml(s.clave)} ${escaparHtml(s.medicamento)} (faltan ${s.faltan})`).join('; ')}</p>` : '';
    const ventana = window.open('', '_blank');
    if (!ventana) return this.mostrar('El navegador bloqueó la ventana para imprimir.', 'error');
    ventana.document.write(`<!doctype html><html lang="es"><head><meta charset="utf-8"><title>Reponer ${escaparHtml(caja.codigo)}</title><style>
      body{font-family:Arial,sans-serif;font-size:12px;margin:24px}h1{font-size:16px;margin:0 0 4px}table{border-collapse:collapse;width:100%;margin-top:12px}
      th,td{border:1px solid #999;padding:6px;text-align:left;vertical-align:top}th{background:#eee}.n{text-align:right}.ok{width:40px}</style></head><body>
      <h1>Reponer ${escaparHtml(caja.codigo)} · ${escaparHtml(caja.nombre)}</h1><div>Toma del estante exactamente este lote: es el que caduca primero.</div>
      <table><thead><tr><th>Clave</th><th>Medicamento</th><th>Toma</th><th>Lote</th><th>Caduca</th><th>Estante</th><th>✓</th></tr></thead><tbody>${filas}</tbody></table>
      ${sin}<script>window.onload=()=>window.print()</script></body></html>`);
    ventana.document.close();
  }

  // ---------- Regresar al estante ----------
  sacar(): void {
    const caja = this.caja();
    const piezas = this.sacarPiezas();
    if (!caja || this.ocupado()) return;
    if (!this.sacarClave() || !this.sacarLote()) return this.mostrar('Elige la clave y el lote que sacas.', 'error');
    if (!piezas || piezas <= 0) return this.mostrar('Escribe las piezas que regresas al estante.', 'error');
    if (!this.sacarMotivo().trim()) return this.mostrar('Escribe por qué las sacas (ej. lote por caducar).', 'error');
    this.ocupado.set(true);
    this.cajas.sacar(caja.codigo, this.sacarClave(), this.sacarLote(), piezas, this.sacarMotivo().trim()).subscribe({
      next: (actualizada) => {
        this.ocupado.set(false);
        this.caja.set(actualizada);
        this.ultimoSacado.set({ codigo: caja.codigo, clave: this.sacarClave(), lote: this.sacarLote(), piezas });
        this.sacarClave.set('');
        this.sacarLote.set('');
        this.sacarPiezas.set(null);
        this.sacarMotivo.set('');
        this.cargarGuia();
      },
      error: (e) => {
        this.ocupado.set(false);
        this.mostrar(mensajeDeError(e), 'error');
      },
    });
  }

  /** Vuelve a meter a la caja lo último que se regresó al estante (mismo lote y piezas). */
  deshacerSacado(): void {
    const u = this.ultimoSacado();
    if (!u || this.ocupado()) return;
    this.ocupado.set(true);
    this.cajas.deshacerSacado(u.codigo, u.clave, u.lote, u.piezas).subscribe({
      next: (actualizada) => {
        this.ocupado.set(false);
        this.caja.set(actualizada);
        this.ultimoSacado.set(null);
        this.cargarGuia();
        this.mostrar(`Listo: ${u.piezas} pz de ${u.clave} (lote ${u.lote}) volvieron a la caja.`, 'info');
      },
      error: (e) => {
        this.ocupado.set(false);
        this.ultimoSacado.set(null);
        this.mostrar(mensajeDeError(e, 'No se pudo deshacer.'), 'error');
      },
    });
  }

  // ---------- Entregar ----------
  irAEntregar(): void {
    document.getElementById('entregar-caja')?.scrollIntoView({ behavior: 'smooth', block: 'start' });
    setTimeout(() => document.getElementById('turno')?.focus(), 400);
  }

  /** Lo que le falta a la caja para salir completa (sin contar red fría, que sale del refrigerador al entregar). */
  readonly faltantesParaEntregar = computed(() => this.renglones().filter((r) => !r.aparte && r.falta > 0));

  /** Sale completa o, si le falta algo, incompleta con motivo; vacía no. */
  readonly puedeEntregar = computed(() => {
    const caja = this.caja();
    if (!caja || caja.estado === 'ENTREGADA') return false;
    return caja.estado === 'COMPLETA' || this.renglones().some((r) => r.aparte || r.tiene > 0);
  });

  /** Atajo para el motivo más común. */
  motivoSinExistencia(): void {
    const claves = this.faltantesParaEntregar().map((r) => r.clave).join(', ');
    this.motivoIncompleta.set(`Sin existencia en Farmacia${claves ? ': ' + claves : ''}`);
  }

  entregar(): void {
    const caja = this.caja();
    const turno = this.turno();
    if (!caja || !this.puedeEntregar() || this.ocupado()) return;
    if (!turno) return this.mostrar('Elige el turno del vale.', 'error');
    if (!this.medico().trim() || !this.sala().trim()) return this.mostrar('Escribe el médico anestesiólogo y la sala.', 'error');
    if (this.faltantesParaEntregar().length && !this.motivoIncompleta().trim()) return this.mostrar('La caja sale incompleta: escribe el motivo.', 'error');
    if (!this.revisado()) return this.mostrar('Revisa el contenido con el médico y marca la casilla.', 'error');
    this.ocupado.set(true);
    this.cajas.entregar(caja.codigo, turno, this.sala().trim(), this.medico().trim(), this.medicoUsuario(), this.motivoIncompleta().trim() || null).subscribe({
      next: (actualizada) => {
        this.ocupado.set(false);
        this.abrir(actualizada);
        this.mostrar(`Caja ${actualizada.codigo} entregada a ${actualizada.valeAbierto?.medico}.`, 'info');
      },
      error: (e) => {
        this.ocupado.set(false);
        this.mostrar(mensajeDeError(e, 'No se pudo entregar la caja.'), 'error');
      },
    });
  }

  /** Al escribir el nombre se sugieren médicos de Intelisis; si no está, se queda el nombre escrito. */
  escribirMedico(texto: string): void {
    this.medico.set(texto);
    this.medicoUsuario.set(null);
    if (texto.trim().length < 3) {
      this.medicosSugeridos.set([]);
      return;
    }
    this.cajas.medicos(texto.trim()).subscribe({ next: (lista) => this.medicosSugeridos.set(lista), error: () => this.medicosSugeridos.set([]) });
  }

  elegirMedico(medico: MedicoIntelisis): void {
    this.medico.set(medico.nombre);
    this.medicoUsuario.set(medico.usuario);
    this.medicosSugeridos.set([]);
  }

  llaveMedico(m: MedicoIntelisis): string {
    return m.usuario || `nombre:${m.nombre}`;
  }

  /** Elegir de la lista; "Otro" abre el campo para escribir el nombre (y buscar en Intelisis). */
  elegirDeLista(llave: string): void {
    this.medicosSugeridos.set([]);
    if (llave === '__otro') {
      this.medicoOtro.set(true);
      this.medico.set('');
      this.medicoUsuario.set(null);
      setTimeout(() => document.getElementById('medico')?.focus());
      return;
    }
    this.medicoOtro.set(false);
    const m = this.anestesiologos().find((x) => this.llaveMedico(x) === llave);
    if (!m) {
      this.medico.set('');
      this.medicoUsuario.set(null);
      return;
    }
    this.medico.set(m.nombre);
    this.medicoUsuario.set(m.usuario);
  }

  // ---------- Recibir ----------
  /** Busca en Intelisis por expediente (si trae números) o por nombre; si hay varios, se elige de la lista. */
  buscarPaciente(): void {
    const texto = this.usoBusqueda().trim();
    this.avisoPaciente.set('');
    if (!texto) return this.avisoPaciente.set('Escribe el expediente o el nombre del paciente.');
    const porExpediente = /\d/.test(texto);
    if (!porExpediente && texto.replace(/\s/g, '').length < 4) return this.avisoPaciente.set('Escribe al menos nombre y un apellido.');
    this.buscandoPaciente.set(true);
    this.resultadosPaciente.set([]);
    this.api.buscarPacientes(porExpediente ? 'EXPEDIENTE' : 'NOMBRE', texto).subscribe({
      next: (lista) => {
        this.buscandoPaciente.set(false);
        const conExpediente = lista.filter((p) => p.expediente);
        if (!conExpediente.length) {
          this.avisoPaciente.set(porExpediente ? `El expediente ${texto} no existe en Intelisis.` : `No se encontró a "${texto}" en Intelisis.`);
          return;
        }
        const exacto = porExpediente ? conExpediente.find((p) => p.expediente!.toUpperCase() === texto.toUpperCase()) : undefined;
        if (exacto || conExpediente.length === 1) return this.elegirPaciente(exacto ?? conExpediente[0]);
        this.resultadosPaciente.set(conExpediente.slice(0, 10));
        this.mensaje.set('');
      },
      error: (e) => {
        this.buscandoPaciente.set(false);
        // Sin Intelisis no se puede buscar: se ofrece capturarlo a mano para no detener la devolución.
        this.avisoPaciente.set(mensajeDeError(e, 'No se pudo consultar Intelisis.'));
        this.aMano.set(true);
      },
    });
  }

  /**
   * El despachador no sabe a qué paciente se aplicó (no siempre les dan la receta): la baja se hace igual, a nombre de
   * "paciente no identificado". La baja del día en Intelisis va por clave y lote, así que no cambia.
   */
  pacienteNoIdentificado(): void {
    this.elegirPaciente({ expediente: PACIENTE_NO_IDENTIFICADO.expediente, nombre: PACIENTE_NO_IDENTIFICADO.nombre, curp: null });
  }

  readonly esNoIdentificado = computed(() => this.usoExpediente() === PACIENTE_NO_IDENTIFICADO.expediente);

  /** Paciente capturado a mano (Intelisis no responde o no lo encuentra): expediente y nombre como vienen en sus documentos. */
  usarCapturaAMano(): void {
    const expediente = this.manoExpediente().trim();
    const nombre = this.manoNombre().trim();
    if (!expediente || !nombre) return this.avisoPaciente.set('Escribe el expediente y el nombre completo del paciente.');
    if (expediente.length > 30 || nombre.length > 250) return this.avisoPaciente.set('El expediente o el nombre es demasiado largo.');
    this.elegirPaciente({ expediente, nombre: nombre.toUpperCase(), curp: null });
  }

  agregarUso(): void {
    const piezas = this.usoPiezas();
    this.avisoUso.set('');
    if (!this.usoExpediente().trim() || !this.usoNombre().trim()) return this.avisoUso.set('Busca al paciente por su expediente.');
    if (!this.usoClave()) return this.avisoUso.set('Elige el medicamento que se le aplicó.');
    if (!piezas || piezas <= 0 || !Number.isInteger(piezas)) return this.avisoUso.set('Escribe las piezas que se le aplicaron.');
    // No se puede aplicar más de lo que salió en la caja ni de lo que el checklist dice que no regresó. Si ya se
    // asignó todo a otro paciente, lo que falta se le quita a ese (se "pasa" de un paciente a otro).
    const r = this.resumenVale().find((x) => x.clave === this.usoClave());
    if (r) {
      const total = r.revisado ? r.noRegreso : r.tiene;
      const disponibles = total - r.utilizado;
      const expediente = this.usoExpediente().trim().toUpperCase();
      const deOtros = this.usos().filter((u) => u.clave === r.clave && u.expediente.toUpperCase() !== expediente);
      const deOtrosPiezas = deOtros.reduce((t, u) => t + u.piezas, 0);
      if (piezas > disponibles + deOtrosPiezas) {
        const yaEste = r.utilizado - deOtrosPiezas;
        return this.avisoUso.set(`De ${r.clave} ${r.revisado ? `no regresaron ${total}` : `salieron ${total}`}`
          + (yaEste > 0 ? ` y a este paciente ya le asignaste ${yaEste}` : '') + `: no puedes asignarle ${piezas}.`);
      }
      let pasar = piezas - Math.max(disponibles, 0);
      if (pasar > 0) {
        const quitados: string[] = [];
        this.usos.update((lista) => lista.flatMap((u) => {
          if (pasar <= 0 || u.clave !== r.clave || u.expediente.toUpperCase() === expediente) return [u];
          const quita = Math.min(pasar, u.piezas);
          pasar -= quita;
          quitados.push(`${quita} de ${u.nombre}`);
          return u.piezas - quita > 0 ? [{ ...u, piezas: u.piezas - quita }] : [];
        }));
        this.avisoUso.set(`Se pasaron a ${this.usoNombre()}: ${quitados.join(', ')} (${r.clave}).`);
      }
    }
    this.usos.update((lista) => [
      ...lista,
      { id: this.siguienteUso++, expediente: this.usoExpediente().trim(), nombre: this.usoNombre().trim(), clave: this.usoClave(), piezas },
    ]);
    this.usoClave.set('');
    this.usoPiezas.set(null);
    this.mensaje.set('');
  }

  /** Lo asignado, agrupado por paciente (una línea por paciente; el detalle se despliega). */
  readonly usosPorPaciente = computed(() => {
    const grupos = new Map<string, { expediente: string; nombre: string; piezas: number; usos: Uso[] }>();
    for (const u of this.usos()) {
      const llavePaciente = u.expediente.toUpperCase();
      const g = grupos.get(llavePaciente) ?? { expediente: u.expediente, nombre: u.nombre, piezas: 0, usos: [] };
      g.piezas += u.piezas;
      g.usos.push(u);
      grupos.set(llavePaciente, g);
    }
    return [...grupos.values()];
  });

  /** Piezas que todavía no tienen paciente (sin contar lo que se rompió o se perdió). */
  readonly totalPorAsignar = computed(() => this.porAsignar().reduce((t, r) => t + r.porAsignar, 0));

  /**
   * Un clic: todo lo que no regresó (y no se rompió ni se perdió) se aplicó a este paciente. Si fue a varios
   * pacientes, se asigna medicamento por medicamento.
   */
  asignarTodoAlPaciente(): void {
    const expediente = this.usoExpediente().trim();
    const nombre = this.usoNombre().trim();
    const pendientes = this.porAsignar();
    if (!expediente || !nombre || !pendientes.length) return;
    this.usos.update((lista) => [
      ...lista,
      ...pendientes.map((r) => ({ id: this.siguienteUso++, expediente, nombre, clave: r.clave, piezas: r.porAsignar })),
    ]);
    this.usoClave.set('');
    this.usoPiezas.set(null);
    this.avisoUso.set('');
  }

  /**
   * "Un medicamento fue a otro paciente": se elige al otro paciente y, medicamento por medicamento, lo que se le dio
   * (se le quita al primero). Si todavía no se asignó nada, solo abre la lista para el paciente actual.
   */
  asignarPorMedicamento(): void {
    this.porUno.set(true);
    this.avisoUso.set('');
    if (this.usos().length) this.otroPaciente();
  }

  /** Nombre corto para la lista de medicamentos (los del catálogo son larguísimos). */
  nombreCorto(nombre: string): string {
    return nombre.length > 45 ? nombre.slice(0, 44).trimEnd() + '…' : nombre;
  }

  quitarUso(id: number): void {
    this.usos.update((lista) => lista.filter((u) => u.id !== id));
  }

  elegirPaciente(paciente: Paciente): void {
    this.usoExpediente.set(paciente.expediente ?? '');
    this.usoNombre.set(paciente.nombre);
    this.resultadosPaciente.set([]);
    this.usoBusqueda.set('');
    this.avisoPaciente.set('');
    this.aMano.set(false);
    this.manoExpediente.set('');
    this.manoNombre.set('');
    this.mensaje.set('');
  }

  otroPaciente(): void {
    this.usoExpediente.set('');
    this.usoNombre.set('');
    this.usoBusqueda.set('');
    this.resultadosPaciente.set([]);
    this.avisoPaciente.set('');
  }

  recibir(): void {
    const caja = this.caja();
    if (!caja || caja.estado !== 'ENTREGADA' || this.faltanParaRecibir().length || this.ocupado()) return;
    const usos = this.usos().map(({ expediente, nombre, clave, piezas }) => ({ expediente, nombre, clave, piezas }));
    const total = usos.reduce((t, u) => t + u.piezas, 0);
    this.ocupado.set(true);
    const devueltos = this.resumenVale().flatMap((r) => r.lotesChecklist.map((l) => ({ clave: r.clave, lote: l.lote, piezas: l.regreso ?? 0 })));
    const faltaron = this.resumenVale().filter((r) => r.faltante > 0).map((r) => `${r.clave} (${r.faltante})`);
    const valeId = caja.vales.find((v) => !v.recibidoEn)?.id;
    this.cajas.recibir(caja.codigo, usos, this.justificacion().trim(), devueltos, this.hayFaltantes() ? this.motivoFaltante().trim() : '').subscribe({
      next: (actualizada) => {
        this.ocupado.set(false);
        this.abrir(actualizada);
        this.cargarExtras();
        this.cajas.cargar().subscribe();
        this.mostrar(
          (total
            ? `Caja recibida. Se registraron ${total} piezas utilizadas como entrega de Farmacia; repón la caja antes de volver a entregarla.`
            : 'Caja recibida completa.')
            + (faltaron.length ? ` No regresó: ${faltaron.join(', ')}; quedó como extravío y hay que reponerlo.` : ''),
          faltaron.length ? 'error' : 'info',
        );
        // Al recibir: el vale y, si se usó algo, la hoja de baja de esta caja (una por paciente, solo lo que se dio).
        if (valeId) {
          this.imprimirVale(valeId);
          if (total) this.imprimirHojasVale(valeId);
        }
      },
      error: (e) => {
        this.ocupado.set(false);
        this.mostrar(mensajeDeError(e, 'No se pudo recibir la caja.'), 'error');
      },
    });
  }

  verIndicacion(valeId: number, expediente: string): void {
    this.cajas.indicacion(valeId, expediente).subscribe({
      next: (pdf) => window.open(URL.createObjectURL(pdf), '_blank'),
      error: (e) => this.mostrar(mensajeDeError(e, 'No se pudo abrir la indicación médica.'), 'error'),
    });
  }

  /** Abre el vale para imprimir: el de una salida o, sin vale, uno en blanco con lo que trae la caja. */
  imprimirVale(valeId?: number): void {
    const caja = this.caja();
    if (!caja) return;
    const parametros = new URLSearchParams({ caja: caja.codigo, ...(valeId ? { vale: String(valeId) } : {}) });
    window.open(`/farmacia/quirofano/vale?${parametros}`, '_blank');
  }

  async valePdf(valeId?: number): Promise<void> {
    const caja = this.caja();
    if (!caja) return;
    descargarValePdf(datosVale(caja, caja.vales.find((v) => v.id === valeId) ?? null), await cargarLogo());
  }

  valeExcel(valeId?: number): void {
    const caja = this.caja();
    if (caja) descargarValeExcel(datosVale(caja, caja.vales.find((v) => v.id === valeId) ?? null));
  }

  // Ya no hay baja por volumen del día en Intelisis (dic 2026): no hay "Terminar el día" en Quirófano.

  /** Hojas de baja de un vale (una por paciente, solo con lo que se usó). */
  imprimirHojasVale(valeId: number): void {
    window.open(`/farmacia/hospitalizacion/imprimir/bajas?${new URLSearchParams({ valeQx: String(valeId) })}`, '_blank');
  }

  /** El vale tiene algo dado de baja: lo usado de la caja o un temporal que se usó. */
  conBaja(r: { usadas: number; extras: ExtraQuirofano[] }): boolean {
    return r.usadas > 0 || r.extras.some((e) => !e.pendiente && e.usadas > 0);
  }

  /** Vales del día elegido con algo dado de baja (para imprimir todas sus hojas juntas). */
  readonly valesConBaja = computed(() => this.valesDelDia().filter((r) => this.conBaja(r)));

  imprimirHojasDelDia(): void {
    const ids = this.valesConBaja().map((r) => r.vale.id).join(',');
    if (ids) window.open(`/farmacia/hospitalizacion/imprimir/bajas?${new URLSearchParams({ valeQx: ids })}`, '_blank');
  }

  turnoEtiqueta(turno: string): string {
    return this.turnos.find((t) => t.valor === turno)?.etiqueta ?? turno;
  }

  private mostrar(texto: string, tipo: 'info' | 'error' | 'warn'): void {
    this.mensaje.set(texto);
    this.tipoMensaje.set(tipo);
  }
}
