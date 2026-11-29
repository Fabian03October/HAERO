import { Paginacion, Paginador } from '../../../shared/paginador/paginador';
import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ROL_ETIQUETA, Session } from '../../../auth/session';
import { Topbar } from '../../../shared/topbar/topbar';
import { Sidebar } from '../../../shared/sidebar/sidebar';
import { mensajeDeError } from '../../../almacen/almacen-api';
import { FARMACIA_MENU } from '../../farmacia-nav';
import { Baja, FarmaciaApi, MotivoBaja } from '../../farmacia-api';
import { diaLocal } from '../../../shared/fechas';

type Vista = 'CADUCADOS' | 'MERMAS' | 'TODAS';

// Farmacia · Caducados y mermas (HU35): solo consulta y reportes. Lo que caduca hoy pasa solo a esta lista a las
// 00:00 (el sistema lo da de baja); los daños y extravíos se dan de baja en Existencias, en el renglón del lote.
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

  readonly motivoTexto: Record<MotivoBaja, string> = { CADUCIDAD: 'Caducidad', DANO: 'Daño', EXTRAVIO: 'Extravío' };

  // Alerta: lo que el sistema dio de baja hoy por caducidad (hay que retirarlo del estante y entregarlo).
  readonly caducadosHoy = computed(() => this.bajas().filter((b) => b.motivo === 'CADUCIDAD' && b.fecha.slice(0, 10) === this.hoy));
  readonly piezasHoy = computed(() => this.caducadosHoy().reduce((t, b) => t + b.piezas, 0));

  readonly filtradas = computed(() => {
    const desde = this.desde() || '0000-01-01';
    const hasta = this.hasta() || '9999-12-31';
    return this.bajas().filter((b) => {
      const dia = b.fecha.slice(0, 10);
      const tipo = this.vista() === 'TODAS' || (this.vista() === 'CADUCADOS' ? b.motivo === 'CADUCIDAD' : b.motivo !== 'CADUCIDAD');
      return tipo && dia >= desde && dia <= hasta;
    });
  });
  readonly piezasFiltradas = computed(() => this.filtradas().reduce((t, b) => t + b.piezas, 0));
  readonly pagBajas = new Paginacion(() => this.filtradas());
  readonly cuenta = computed(() => ({
    CADUCADOS: this.bajas().filter((b) => b.motivo === 'CADUCIDAD').length,
    MERMAS: this.bajas().filter((b) => b.motivo !== 'CADUCIDAD').length,
    TODAS: this.bajas().length,
  }));

  constructor() {
    // Al pedir la lista, el servidor da de baja lo que haya caducado y no se haya dado de baja todavía.
    this.api.bajas().subscribe({
      next: (bajas) => {
        this.bajas.set(bajas);
        this.cargando.set(false);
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
      const titulo = this.vista() === 'CADUCADOS' ? 'Reporte de caducados' : this.vista() === 'MERMAS' ? 'Reporte de daños y extravíos' : 'Reporte de bajas';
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
