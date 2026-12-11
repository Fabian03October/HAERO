import { ActivatedRoute } from '@angular/router';
import { Component, computed, inject, signal } from '@angular/core';
import { Location } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ROL_ETIQUETA, Session } from '../../../auth/session';
import { Topbar } from '../../../shared/topbar/topbar';
import { Sidebar } from '../../../shared/sidebar/sidebar';
import { leerGs1 } from '../../../shared/gs1';
import { mensajeDeError } from '../../../almacen/almacen-api';
import { FARMACIA_MENU } from '../../farmacia-nav';
import { forkJoin } from 'rxjs';
import { Devolucion, EntregaEncontrada as EntregaApi, FarmaciaApi, PartidaEntregada as PartidaApi } from '../../farmacia-api';
import { MarcaSeguridad } from '../../../shared/marca-seguridad/marca-seguridad';

// Partida de una entrega que se puede devolver (HU34).
interface PartidaEntregada {
  partidaId: number;
  // Entrega a la que pertenece (el carrito guarda una entrega por medicamento; aquí se ven juntas).
  entregaId: number;
  clave: string;
  medicamento: string;
  lote: string;
  entregada: number;
  // Lo que se captura en esta devolución.
  devolver: number;
  danado: boolean;
  // Cómo se comprobó que la caja que regresa es de este lote (escaneada o revisada a mano).
  verificacion: 'ESCANEO' | 'MANUAL' | null;
}

// Lote sin el sufijo de origen de Intelisis ("6020174 SCC" → "6020174"), en mayúsculas.
function loteBase(lote: string): string {
  return lote.trim().toUpperCase().split(/[ /]/)[0];
}

// Entrega encontrada por folio, expediente o lote.
interface EntregaEncontrada {
  id: number;
  folio: string;
  receta: string;
  expediente: string | null;
  paciente: string;
  fecha: string;
  despachador: string;
  partidas: PartidaEntregada[];
}

// Devolución ya registrada en el día.
interface DevolucionRegistrada {
  folioEntrega: string;
  clave: string;
  lote: string;
  piezas: number;
  danado: boolean;
  hora: string;
  paciente: string;
  expediente: string | null;
}

// Farmacia · Devoluciones (HU34). La entrega se busca por su folio, el de la receta, el
// expediente o el lote; lo devuelto en buen estado regresa al mismo lote y lo dañado queda
// como merma (HU35).
import { abrirHojaBaja } from '../../hojas-baja/abrir-hoja-baja';

type PartidaConEntrega = PartidaApi & { entregaId?: number };

// Junta las entregas de la misma receta y día en una (folios "E-000032, E-000033"); cada partida recuerda su entrega.
export function juntarPorReceta(lista: EntregaApi[]): EntregaApi[] {
  const grupos = new Map<string, EntregaApi>();
  for (const e of lista) {
    const llave = `${e.receta}|${e.fecha.slice(0, 10)}`;
    const partidas = e.partidas.map((p) => ({ ...p, entregaId: e.id }));
    const ya = grupos.get(llave);
    grupos.set(llave, ya ? { ...ya, folio: `${ya.folio}, ${e.folio}`, partidas: [...ya.partidas, ...partidas] } : { ...e, partidas });
  }
  return [...grupos.values()];
}

@Component({
  selector: 'app-devoluciones',
  imports: [MarcaSeguridad, FormsModule, Topbar, Sidebar],
  templateUrl: './devoluciones.html',
  styleUrls: ['../../panel-farmacia/panel-farmacia.css', '../../farmacia-comun.css'],
  styles: [
    '.check { display: flex; align-items: center; gap: 6px; font-size: 12px; }',
    '.motivos { display: flex; flex-wrap: wrap; gap: 6px; margin: 6px 0; }',
    '.btn.chico { padding: 6px 12px; font-size: 13px; }',
    '.motivos .activo { border-color: var(--color-guinda); background: var(--color-guinda-suave); color: var(--color-guinda); }',
    '.etiqueta-campo { font-weight: 600; font-size: 14px; } .etiqueta-campo small { font-weight: 400; color: #777; }',
  ],
})
export class Devoluciones {
  protected readonly session = inject(Session);
  protected readonly rolEtiqueta = ROL_ETIQUETA;
  readonly items = FARMACIA_MENU;

  readonly busqueda = signal('');
  readonly aviso = signal('');
  readonly entrega = signal<EntregaEncontrada | null>(null);
  readonly devolucionesHoy = signal<DevolucionRegistrada[]>([]);
  readonly motivo = signal('');
  // Motivos más comunes; ninguno es obligatorio.
  readonly motivosRapidos = [
    'Error al despachar', 'Cambio de tratamiento', 'Alta del paciente', 'Suspensión médica',
    'Defunción', 'Paciente no lo necesitó', 'Sobró del tratamiento', 'Caja dañada',
  ];
  readonly otro = signal(false);
  elegirOtro(): void {
    this.otro.set(!this.otro());
    this.motivo.set('');
  }
  // Por qué se devuelve: un error al despachar deja lo devuelto pendiente; una receta cancelada la cierra.
  readonly cancelarReceta = signal(false);
  private readonly api = inject(FarmaciaApi);
  // Si la búsqueda trae varias entregas (por ejemplo, por expediente), se elige una.
  readonly encontradas = signal<EntregaApi[]>([]);
  readonly buscando = signal(false);
  readonly guardando = signal(false);
  readonly error = signal('');
  // Caja que regresa: se escanea para comprobar su lote.
  readonly codigoCaja = signal('');
  readonly avisoCaja = signal('');
  // Si la entrega se buscó escaneando la caja, ese lote ya queda comprobado al elegirla.
  private loteBuscado: string | null = null;

  constructor() {
    this.cargarDelDia();
    // Desde Hospitalización o el historial de hojas de baja: llega con la receta o el folio de la entrega ya buscado.
    const buscar = inject(ActivatedRoute).snapshot.queryParamMap.get('buscar');
    this.vieneDeOtraPantalla = !!buscar;
    if (buscar) {
      this.busqueda.set(buscar);
      this.buscar();
    }
  }

  private cargarDelDia(): void {
    this.api.devolucionesDelDia().subscribe({
      next: (lista) => this.devolucionesHoy.set(lista.map((d) => this.aRegistrada(d))),
      error: (error) => this.error.set(mensajeDeError(error, 'No se pudieron cargar las devoluciones de hoy.')),
    });
  }

  readonly partidas = computed(() =>
    (this.entrega()?.partidas ?? []).map((partida) => ({ ...partida, excede: partida.devolver > partida.entregada })),
  );

  readonly faltantes = computed(() => {
    const faltan: string[] = [];
    const partidas = this.partidas();
    if (!partidas.some((partida) => partida.devolver > 0)) faltan.push('las piezas que se devuelven');
    if (partidas.some((partida) => partida.excede)) faltan.push('corregir las partidas con más piezas de las entregadas');
    const sinComprobar = partidas.filter((p) => p.devolver > 0 && !p.verificacion).map((p) => p.lote);
    if (sinComprobar.length) faltan.push(`escanear la caja o revisar el lote impreso de: ${sinComprobar.join(', ')}`);
    return faltan;
  });

  buscar(): void {
    const texto = this.busqueda().trim();
    if (!texto) {
      this.aviso.set('Escribe el folio de la entrega, el expediente o escanea la caja devuelta.');
      return;
    }
    const gs1 = leerGs1(texto);
    if (gs1?.lote) this.busqueda.set(gs1.lote);
    this.loteBuscado = gs1?.lote ?? null;
    // HU34 CA1: por folio de la entrega, folio de la receta, expediente o lote.
    this.buscando.set(true);
    this.ultimaLista = [];
    this.entrega.set(null);
    this.encontradas.set([]);
    this.aviso.set('');
    this.api.buscarEntregas(this.busqueda().trim()).subscribe({
      next: (lista) => {
        this.buscando.set(false);
        // Las entregas de la misma receta y día (el carrito guarda una por medicamento) se ven como una sola.
        lista = juntarPorReceta(lista);
        if (lista.length === 1) this.elegirEntrega(lista[0]);
        else if (lista.length > 1) {
          this.ultimaLista = lista;
          this.encontradas.set(lista);
          this.aviso.set(`${lista.length} entregas coinciden; elige la que se devuelve.`);
        } else this.sinEntregas(this.busqueda().trim());
      },
      error: (error) => {
        this.buscando.set(false);
        this.aviso.set(mensajeDeError(error, 'No se pudo buscar la entrega.'));
      },
    });
  }

  // Solo se devuelve lo que Farmacia entregó en SICOMED. Si el folio es de una receta de Intelisis
  // que aún no se entrega aquí, se explica en lugar de solo decir que no hay resultados.
  private sinEntregas(texto: string): void {
    const general = `No hay entregas en Farmacia con "${texto}". Busca por el folio de la entrega (E-000123), el folio de la receta, el expediente o el lote.`;
    if (!/^\d{4,9}$/.test(texto)) {
      this.aviso.set(general);
      return;
    }
    this.api.recetaDeIntelisis(texto).subscribe({
      next: (receta) =>
        this.aviso.set(
          `La receta ${receta.folio ?? texto} sí existe en Intelisis, pero todavía no se ha entregado en Farmacia, así que no hay nada que devolver. ` +
            'Primero se registra su entrega en Ventanilla › Entrega con receta.',
        ),
      error: () => this.aviso.set(general),
    });
  }

  // Reimprimir la hoja de baja (todas las entregas de esa receta en el día juntas, ya con lo devuelto restado).
  imprimirHojaBaja(entrega: EntregaApi): void {
    const ids = [...new Set(entrega.partidas.map((p) => (p as PartidaConEntrega).entregaId ?? entrega.id))];
    abrirHojaBaja({ id: entrega.id, entregas: ids.length ? ids : [entrega.id] });
  }

  fechaCorta(valor: string): string {
    return new Date(valor).toLocaleString('es-MX', { dateStyle: 'short', timeStyle: 'short' });
  }

  // Llegó desde Hospitalización u Hojas de baja (con ?buscar=): "← Regresar" vuelve a esa pantalla.
  readonly vieneDeOtraPantalla: boolean;
  private readonly location = inject(Location);
  volverAtras(): void {
    this.location.back();
  }

  // Para "← Regresar": la lista de la última búsqueda (si trajo varias entregas).
  private ultimaLista: EntregaApi[] = [];

  /** Deja la entrega elegida sin registrar nada: vuelve a la lista de la búsqueda o al buscador. */
  regresar(): void {
    this.entrega.set(null);
    this.encontradas.set(this.ultimaLista);
    this.aviso.set(this.ultimaLista.length ? `${this.ultimaLista.length} entregas coinciden; elige la que se devuelve.` : '');
    this.motivo.set('');
    this.otro.set(false);
    this.cancelarReceta.set(false);
    this.codigoCaja.set('');
    this.avisoCaja.set('');
    this.error.set('');
  }

  elegirEntrega(entrega: EntregaApi): void {
    this.encontradas.set([]);
    this.aviso.set('');
    this.motivo.set('');
    this.otro.set(false);
    this.cancelarReceta.set(false);
    this.entrega.set({
      id: entrega.id,
      folio: entrega.folio,
      receta: entrega.receta,
      expediente: entrega.expediente,
      paciente: entrega.paciente,
      fecha: new Date(entrega.fecha).toLocaleString('es-MX', { dateStyle: 'short', timeStyle: 'short' }),
      despachador: entrega.despachador,
      // Solo lo que todavía se puede devolver de cada lote (lo ya devuelto o sacado del carrito no sale).
      partidas: entrega.partidas.filter((p) => p.entregada - p.devuelta > 0).map((p) => ({
        partidaId: p.partidaId,
        entregaId: (p as PartidaConEntrega).entregaId ?? entrega.id,
        clave: p.clave,
        medicamento: p.medicamento,
        lote: p.lote,
        entregada: p.entregada - p.devuelta,
        devolver: 0,
        danado: false,
        verificacion: this.loteBuscado && loteBase(p.lote) === loteBase(this.loteBuscado) ? 'ESCANEO' : null,
      })),
    });
    this.codigoCaja.set('');
    this.avisoCaja.set('');
  }

  // Escanea la caja que regresa: si su código trae el lote, se comprueba contra los lotes de la entrega.
  escanearCaja(): void {
    const entrega = this.entrega();
    const codigo = this.codigoCaja().trim();
    if (!entrega || !codigo) return;
    this.codigoCaja.set('');
    const lote = leerGs1(codigo)?.lote;
    if (!lote) {
      this.avisoCaja.set('El código de esta caja no trae el lote: revisa el lote impreso en la caja y marca la casilla de su renglón.');
      return;
    }
    const renglon = entrega.partidas.find((p) => loteBase(p.lote) === loteBase(lote));
    if (!renglon) {
      this.avisoCaja.set(`El lote ${lote} no es de la entrega ${entrega.folio}: esa caja no se puede devolver aquí.`);
      return;
    }
    this.cambiarPartida(entrega.partidas.indexOf(renglon), { verificacion: 'ESCANEO' });
    this.avisoCaja.set(`✓ Lote ${renglon.lote} comprobado. Escribe cuántas piezas regresan.`);
  }

  // Sin lote en el código: el despachador confirma que revisó el lote impreso en la caja.
  revisarAMano(indice: number, revisado: boolean): void {
    this.cambiarPartida(indice, { verificacion: revisado ? 'MANUAL' : null });
  }

  registrar(): void {
    const entrega = this.entrega();
    if (!entrega || this.faltantes().length || this.guardando()) return;
    this.guardando.set(true);
    this.error.set('');
    // Una devolución por entrega (las partidas pueden venir de varias entregas de la misma receta).
    const porEntrega = new Map<number, { partidaId: number; piezas: number; danado: boolean; verificacion: 'ESCANEO' | 'MANUAL' }[]>();
    for (const p of entrega.partidas.filter((x) => x.devolver > 0)) {
      porEntrega.set(p.entregaId, [...(porEntrega.get(p.entregaId) ?? []),
        { partidaId: p.partidaId, piezas: p.devolver, danado: p.danado, verificacion: p.verificacion! }]);
    }
    forkJoin([...porEntrega].map(([id, partidas]) => this.api.registrarDevolucion(id, this.motivo().trim(), partidas, this.cancelarReceta()))).subscribe({
      next: (porCada) => {
        const registradas = porCada.flat();
        this.guardando.set(false);
        const piezas = registradas.reduce((total, d) => total + d.piezas, 0);
        const posterior = registradas.some((d) => d.enResumen === 'DEVOLUCION');
        this.aviso.set(
          `Devolución de ${piezas} piezas registrada en la entrega ${entrega.folio}.` +
            (posterior ? ' Ese día ya se había dado de baja: aparece como "Devolucion Farmacia" en el resumen de hoy.' : ''),
        );
        this.entrega.set(null);
        this.busqueda.set('');
        this.cargarDelDia();
      },
      error: (error) => {
        this.guardando.set(false);
        this.error.set(mensajeDeError(error, 'No se pudo registrar la devolución.'));
      },
    });
  }

  private aRegistrada(devolucion: Devolucion): DevolucionRegistrada {
    return {
      folioEntrega: devolucion.folioEntrega,
      clave: devolucion.clave,
      lote: devolucion.lote,
      piezas: devolucion.piezas,
      danado: devolucion.danado,
      hora: new Date(devolucion.fecha).toLocaleTimeString('es-MX', { hour: '2-digit', minute: '2-digit', hour12: false }),
      paciente: devolucion.paciente,
      expediente: devolucion.expediente,
    };
  }

  cambiarPartida(indice: number, cambios: Partial<PartidaEntregada>): void {
    this.entrega.update((actual) =>
      actual ? { ...actual, partidas: actual.partidas.map((partida, i) => (i === indice ? { ...partida, ...cambios } : partida)) } : actual,
    );
  }
}
