import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { ROL_ETIQUETA, Session } from '../../auth/session';
import { Topbar } from '../../shared/topbar/topbar';
import { Sidebar } from '../../shared/sidebar/sidebar';
import { Paginacion, Paginador } from '../../shared/paginador/paginador';
import { mensajeDeError } from '../../almacen/almacen-api';
import { FARMACIA_MENU } from '../farmacia-nav';
import { menuSupervision } from '../../supervision/supervision-nav';
import { FarmaciaApi, SurtidoHistorial } from '../farmacia-api';
import { abrirHojaBaja, abrirVariasHojas } from './abrir-hoja-baja';

// Historial de surtidos de todas las áreas: cada uno con su hoja de baja para reimprimir.
@Component({
  selector: 'app-hojas-baja',
  imports: [FormsModule, RouterLink, Topbar, Sidebar, Paginador],
  templateUrl: './hojas-baja.html',
  styleUrls: ['../panel-farmacia/panel-farmacia.css', '../farmacia-comun.css'],
})
export class HojasBaja {
  protected readonly session = inject(Session);
  protected readonly rolEtiqueta = ROL_ETIQUETA;
  readonly items = this.session.usuarioActual()?.rol === 'SUPERVISION' ? menuSupervision(this.session.usuarioActual()?.puesto) : FARMACIA_MENU;
  private readonly api = inject(FarmaciaApi);

  readonly areas = [
    { valor: '', etiqueta: 'Todas' },
    { valor: 'VENTANILLA', etiqueta: 'Ventanilla' },
    { valor: 'HOSPITALIZACION', etiqueta: 'Hospitalización' },
    { valor: 'QUIMIOTERAPIA', etiqueta: 'Quimioterapia' },
    { valor: 'QUIROFANO', etiqueta: 'Quirófano' },
  ];
  readonly etiquetaArea: Record<string, string> = Object.fromEntries(this.areas.map((a) => [a.valor, a.etiqueta]));

  desde = this.hoy();
  hasta = this.hoy();
  area = '';
  buscar = '';
  readonly surtidos = signal<SurtidoHistorial[]>([]);
  readonly cargando = signal(false);
  readonly error = signal('');
  readonly aviso = signal('');
  // Filtro por quien surtió: sobre lo ya cargado, con los nombres que vienen en la lista.
  readonly usuario = signal('');
  readonly usuarios = computed(() => [...new Set(this.surtidos().map((s) => s.despachador).filter(Boolean))].sort());
  readonly filtrados = computed(() => {
    const u = this.usuario();
    return u ? this.surtidos().filter((s) => s.despachador === u) : this.surtidos();
  });
  readonly pag = new Paginacion(() => this.filtrados());

  constructor() {
    this.cargar();
  }

  cargar(): void {
    if (this.hasta < this.desde) this.hasta = this.desde;
    this.cargando.set(true);
    this.error.set('');
    this.api.historialSurtidos(this.desde, this.hasta, this.area, this.buscar).subscribe({
      next: (lista) => {
        this.surtidos.set(lista);
        this.cargando.set(false);
      },
      error: (e) => {
        this.cargando.set(false);
        this.error.set(mensajeDeError(e, 'No se pudo cargar el historial.'));
      },
    });
  }

  readonly generandoCenso = signal(false);

  // Cambiar la fecha de un surtido guardado con otra: cualquier químico de Farmacia (queda registrado).
  readonly esFarmacia = this.session.usuarioActual()?.rol === 'FARMACIA';
  readonly cambiandoFecha = signal<number | null>(null);
  readonly hoyIso = new Date().toLocaleDateString('en-CA');
  readonly inicioAnio = `${new Date().getFullYear()}-01-01`;
  nuevaFecha = '';
  motivoFecha = '';
  readonly motivosFecha = ['Se surtió otro día y se capturó después', 'Se equivocó de fecha al surtir', 'Error del médico en la indicación'];
  empezarCambioFecha(s: SurtidoHistorial): void {
    this.error.set('');
    this.aviso.set('');
    this.cambiandoFecha.set(s.id);
    this.nuevaFecha = s.fecha.slice(0, 10);
    this.motivoFecha = '';
  }
  guardarFecha(s: SurtidoHistorial): void {
    if (!this.nuevaFecha) return this.error.set('Pon la fecha real.');
    this.api.cambiarFechaSurtido(s.entregas, this.nuevaFecha, this.motivoFecha.trim()).subscribe({
      next: (cambiadas) => {
        this.cambiandoFecha.set(null);
        this.error.set('');
        this.aviso.set(cambiadas ? `Fecha cambiada al ${this.nuevaFecha.split('-').reverse().join('/')}. El folio cambió al que le toca por su fecha: reimprime su hoja.` : 'Ya tenía esa fecha; no se cambió nada.');
        // El surtido se mueve a su nueva fecha: el filtro se abre hasta ese día para que no parezca que desapareció.
        if (this.nuevaFecha < this.desde) this.desde = this.nuevaFecha;
        if (this.nuevaFecha > this.hasta) this.hasta = this.nuevaFecha;
        this.cargar();
      },
      error: (e) => this.error.set(mensajeDeError(e, 'No se pudo cambiar la fecha.')),
    });
  }

  // Censo de folios internos con los filtros de la pantalla (días y área; "Todas" = una hoja por área).
  descargarCenso(formato: 'xlsx' | 'pdf' = 'xlsx'): void {
    if (this.generandoCenso()) return;
    this.generandoCenso.set(true);
    this.api.censo(this.desde, this.hasta, this.area).subscribe({
      next: async (renglones) => {
        try {
          const { armarCenso, armarCensoPdf } = await import('./censo-excel');
          const archivo = formato === 'pdf'
            ? await armarCensoPdf(renglones, this.desde, this.hasta)
            : new Blob([await armarCenso(renglones, this.desde, this.hasta)], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' });
          const enlace = document.createElement('a');
          enlace.href = URL.createObjectURL(archivo);
          enlace.download = `censo-${(this.area || 'todas').toLowerCase()}-${this.desde}${this.hasta !== this.desde ? '-al-' + this.hasta : ''}.${formato}`;
          enlace.click();
          URL.revokeObjectURL(enlace.href);
        } finally {
          this.generandoCenso.set(false);
        }
      },
      error: (e) => {
        this.generandoCenso.set(false);
        this.error.set(mensajeDeError(e, 'No se pudo armar el censo.'));
      },
    });
  }

  imprimir(s: SurtidoHistorial): void {
    abrirHojaBaja(s);
  }

  // Varias hojas a la vez: se marcan y salen juntas en una sola impresión.
  readonly elegidas = signal<ReadonlyMap<number, SurtidoHistorial>>(new Map());
  alternarHoja(s: SurtidoHistorial): void {
    this.elegidas.update((m) => { const n = new Map(m); if (n.has(s.id)) n.delete(s.id); else n.set(s.id, s); return n; });
  }
  imprimirElegidas(): void {
    if (this.elegidas().size) abrirVariasHojas([...this.elegidas().values()]);
  }

  fechaHora(valor: string): string {
    return new Date(valor).toLocaleString('es-MX', { dateStyle: 'short', timeStyle: 'short' });
  }

  private hoy(): string {
    const ahora = new Date();
    return `${ahora.getFullYear()}-${String(ahora.getMonth() + 1).padStart(2, '0')}-${String(ahora.getDate()).padStart(2, '0')}`;
  }
}
