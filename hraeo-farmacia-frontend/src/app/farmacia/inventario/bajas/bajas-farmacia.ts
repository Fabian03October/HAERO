import { Paginacion, Paginador } from '../../../shared/paginador/paginador';
import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ROL_ETIQUETA, Session } from '../../../auth/session';
import { Topbar } from '../../../shared/topbar/topbar';
import { Sidebar } from '../../../shared/sidebar/sidebar';
import { mensajeDeError } from '../../../almacen/almacen-api';
import { FARMACIA_MENU } from '../../farmacia-nav';
import { Baja, FarmaciaApi, MOTIVO_BAJA_TEXTO, MotivoBaja } from '../../farmacia-api';
import { diaLocal } from '../../../shared/fechas';
import { CajasQuirofano, PiezasEnCaja } from '../../cajas-quirofano/cajas-quirofano';
import { ActaCaducos, MOTIVO_ACTA, PendienteActa, diasSinRecibir, mostrarActa } from '../../../shared/actas-caducos/actas-caducos';

type Vista = 'CADUCADOS' | 'MERMAS' | 'STOCK' | 'TODAS';

const TITULO_REPORTE: Record<Vista, string> = {
  CADUCADOS: 'Reporte de caducados', MERMAS: 'Reporte de daños y extravíos', STOCK: 'Reporte de stock de áreas', TODAS: 'Reporte de bajas',
};

function vistaDe(motivo: MotivoBaja): Vista {
  return motivo === 'CADUCIDAD' ? 'CADUCADOS' : motivo === 'STOCK_AREA' ? 'STOCK' : 'MERMAS';
}

// Farmacia · Caducados y mermas (HU35): solo consulta y reportes. Lo que caduca hoy pasa solo a esta lista a las
// 00:00 (el sistema lo da de baja); los daños, extravíos y stock de áreas se dan de baja en Existencias, en el renglón del lote.
@Component({
  selector: 'app-bajas-farmacia',
  imports: [Paginador, FormsModule, Topbar, Sidebar],
  templateUrl: './bajas-farmacia.html',
  styleUrls: ['../../panel-farmacia/panel-farmacia.css', '../../farmacia-comun.css'],
})
export class BajasFarmacia {
  protected readonly session = inject(Session);
  protected readonly rolEtiqueta = ROL_ETIQUETA;
  readonly items = FARMACIA_MENU;
  private readonly api = inject(FarmaciaApi);

  readonly hoy = diaLocal();
  readonly vista = signal<Vista>('CADUCADOS');
  readonly desde = signal(this.hoy.slice(0, 8) + '01');
  readonly hasta = signal(this.hoy);
  readonly bajas = signal<Baja[]>([]);
  readonly cargando = signal(true);
  readonly generando = signal(false);
  readonly error = signal('');

  readonly motivoTexto = MOTIVO_BAJA_TEXTO;

  // Alerta: lo que el sistema dio de baja hoy por caducidad (hay que retirarlo del estante y entregarlo).
  readonly caducadosHoy = computed(() => this.bajas().filter((b) => b.motivo === 'CADUCIDAD' && b.fecha.slice(0, 10) === this.hoy));
  readonly piezasHoy = computed(() => this.caducadosHoy().reduce((t, b) => t + b.piezas, 0));

  readonly filtradas = computed(() => {
    const desde = this.desde() || '0000-01-01';
    const hasta = this.hasta() || '9999-12-31';
    return this.bajas().filter((b) => {
      const dia = b.fecha.slice(0, 10);
      const tipo = this.vista() === 'TODAS' || vistaDe(b.motivo) === this.vista();
      return tipo && dia >= desde && dia <= hasta;
    });
  });
  readonly piezasFiltradas = computed(() => this.filtradas().reduce((t, b) => t + b.piezas, 0));
  readonly pagBajas = new Paginacion(() => this.filtradas());
  readonly cuenta = computed(() => ({
    CADUCADOS: this.bajas().filter((b) => vistaDe(b.motivo) === 'CADUCADOS').length,
    MERMAS: this.bajas().filter((b) => vistaDe(b.motivo) === 'MERMAS').length,
    STOCK: this.bajas().filter((b) => vistaDe(b.motivo) === 'STOCK').length,
    TODAS: this.bajas().length,
  }));

  // ---------- Acta de entrega a Almacén (caducados y dañados; un extravío no se entrega) ----------
  protected readonly motivoActa = MOTIVO_ACTA;
  protected readonly diasSinRecibir = diasSinRecibir;
  readonly pendientes = signal<PendienteActa[]>([]);
  readonly actas = signal<ActaCaducos[]>([]);
  readonly elegidas = signal<ReadonlySet<number>>(new Set());
  readonly observacionesActa = signal('');
  readonly creandoActa = signal(false);
  readonly avisoActa = signal('');
  readonly pagPendientes = new Paginacion(() => this.pendientes());
  readonly pagActas = new Paginacion(() => this.actas());
  readonly actasAtrasadas = computed(() => this.actas().filter((a) => a.estatus === 'ENVIADA' && diasSinRecibir(a) >= 2));
  readonly puedeEntregar = computed(() => this.session.usuarioActual()?.rol === 'FARMACIA');

  // Deshacer un acta mal armada (todo Farmacia): queda a su nombre, cuándo y por qué.
  readonly puedeDeshacer = signal(false);
  readonly deshaciendo = signal<number | null>(null);
  readonly motivoDeshacer = signal('');
  readonly guardandoDeshacer = signal(false);

  deshacerActa(acta: ActaCaducos): void {
    const motivo = this.motivoDeshacer().trim();
    if (!motivo || this.guardandoDeshacer()) return;
    this.guardandoDeshacer.set(true);
    this.api.deshacerActa(acta.id, motivo).subscribe({
      next: () => {
        this.guardandoDeshacer.set(false);
        this.deshaciendo.set(null);
        this.motivoDeshacer.set('');
        this.avisoActa.set(`Acta ${acta.folio} deshecha. Sus lotes volvieron a "pendientes de entregar": arma el acta correcta.`);
        this.cargarActas();
      },
      error: (error) => {
        this.guardandoDeshacer.set(false);
        this.error.set(mensajeDeError(error, 'No se pudo deshacer el acta.'));
        this.cargarActas();
      },
    });
  }

  alternarPendiente(id: number): void {
    const s = new Set(this.elegidas());
    if (!s.delete(id)) s.add(id);
    this.elegidas.set(s);
  }

  private cargarActas(): void {
    this.api.pendientesActa().subscribe({
      next: (lista) => {
        this.pendientes.set(lista);
        this.elegidas.set(new Set(lista.map((p) => p.bajaId)));
      },
      error: () => this.pendientes.set([]),
    });
    this.api.actasCaducos().subscribe({ next: (lista) => this.actas.set(lista), error: () => this.actas.set([]) });
  }

  crearActa(): void {
    const ids = [...this.elegidas()];
    if (!ids.length || this.creandoActa()) return;
    this.creandoActa.set(true);
    this.avisoActa.set('');
    // La pestaña se abre en el clic; después el navegador la bloquearía.
    const pestana = window.open('', '_blank');
    this.api.crearActa(ids, this.observacionesActa().trim()).subscribe({
      next: (acta) => {
        this.creandoActa.set(false);
        this.observacionesActa.set('');
        this.avisoActa.set(`Acta ${acta.folio} creada con ${acta.partidas.length} lotes. Imprímela, fírmenla y entréguenla con el medicamento; Almacén la marcará como recibida.`);
        void mostrarActa(acta, this.session.usuarioActual()?.nombreCompleto ?? '', pestana);
        this.cargarActas();
      },
      error: (error) => {
        this.creandoActa.set(false);
        pestana?.close();
        this.error.set(mensajeDeError(error, 'No se pudo crear el acta.'));
        this.cargarActas();
      },
    });
  }

  imprimirActa(acta: ActaCaducos): void {
    void mostrarActa(acta, this.session.usuarioActual()?.nombreCompleto ?? '', window.open('', '_blank'));
  }

  // Piezas caducadas que siguen dentro de una caja de quirófano (la caja ya no puede salir así).
  readonly caducadasEnCajas = signal<PiezasEnCaja[]>([]);

  constructor() {
    inject(CajasQuirofano).enCajas().subscribe({
      next: (lista) => this.caducadasEnCajas.set(lista.filter((p) => p.caducidad.slice(0, 10) <= this.hoy)),
      error: () => this.caducadasEnCajas.set([]),
    });
    this.cargarActas();
    this.api.puedoCorregirLotes().subscribe({ next: (si) => this.puedeDeshacer.set(si), error: () => this.puedeDeshacer.set(false) });
    // Al pedir la lista, el servidor da de baja lo que haya caducado y no se haya dado de baja todavía.
    this.api.bajas().subscribe({
      next: (bajas) => {
        this.bajas.set(bajas);
        this.cargando.set(false);
        // La baja automática pudo agregar pendientes de entregar.
        this.cargarActas();
      },
      error: (error) => {
        this.cargando.set(false);
        this.error.set(mensajeDeError(error, 'No se pudieron cargar las bajas.'));
      },
    });
  }

  verHoy(): void {
    this.vista.set('CADUCADOS');
    this.desde.set(this.hoy);
    this.hasta.set(this.hoy);
  }

  async reporte(formato: 'pdf' | 'excel'): Promise<void> {
    if (this.generando()) return;
    this.generando.set(true);
    try {
      const { armarReporteBajas } = await import('./reporte-bajas');
      const { cargarLogo } = await import('../../../almacen/despacho/salidas-registradas/comprobante-salidas');
      const titulo = TITULO_REPORTE[this.vista()];
      const periodo = this.desde() === this.hasta() ? this.fecha(this.desde()) : `${this.fecha(this.desde())} al ${this.fecha(this.hasta())}`;
      const doc = armarReporteBajas(this.filtradas(), titulo, periodo, this.session.usuarioActual()?.nombreCompleto ?? '', await cargarLogo());
      const archivo = `${titulo.toLowerCase().replace(/[^a-z0-9]+/g, '-')}-${this.desde()}-${this.hasta()}`;
      if (formato === 'pdf') {
        doc.save(`${archivo}.pdf`);
      } else {
        const { descargarExcel } = await import('../../../shared/reporte-excel');
        await descargarExcel(doc, archivo);
      }
    } catch {
      this.error.set('No se pudo generar el reporte. Intenta de nuevo.');
    } finally {
      this.generando.set(false);
    }
  }

  fecha(valor: string): string {
    if (!valor) return '—';
    const [anio, mes, dia] = valor.slice(0, 10).split('-');
    return `${dia}/${mes}/${anio}`;
  }
}
