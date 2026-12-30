import { Component, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Session } from '../../auth/session';
import { FormsModule } from '@angular/forms';
import { AuditoriaApi } from './auditoria-api';
import { Columna, Fila, TablaReporte } from './tabla-reporte';
import { fechaHora, dia, contadores } from './auditoria-comun';

interface Responsable { clave: string; descripcion: string; piezas: number; responsable: string | null; desde: string | null; asignadoPor: string | null }
interface PeriodoResponsable { responsable: string; desde: string; asignadoPor: string; motivo: string | null; hasta: string | null; quitadoPor: string | null; motivoQuitado: string | null }

// Responsables por clave: quién responde hoy por cada clave con existencia y, al dar clic, quién lo hizo antes y desde/hasta cuándo.
@Component({
  selector: 'app-responsables-auditoria',
  imports: [FormsModule, RouterLink, TablaReporte],
  styleUrls: ['../../almacen/recepcion-almacen/recepcion-comun.css', '../../almacen/despacho/despacho-comun.css', './reportes.css'],
  template: `
    <header class="screen-heading">
      <p class="eyebrow">Auditoría · Solo lectura</p>
      <h1>Responsables por clave</h1>
      <p>Cada clave con existencia en Farmacia y el químico que responde por ella hoy. Las que no tienen responsable van primero.
        Da clic en una clave para ver quién fue responsable antes, desde y hasta cuándo, quién lo asignó y por qué.</p>
    </header>
    <div class="counters-row">
      <span>Claves con existencia: <strong>{{ datos().length }}</strong></span>
      <span>Sin responsable: <strong>{{ sinResponsable() }}</strong></span>
    </div>
    <section class="card">
      <div class="report-filters">
        <input [ngModel]="buscar()" (ngModelChange)="buscar.set($event)" placeholder="Clave, medicamento o químico" />
        @if (puedeAsignar) { <a class="export-button" routerLink="/supervision/farmacia/responsables">Asignar claves a un químico</a> }
      </div>
      <app-tabla-reporte id="responsables-auditoria" titulo="Responsables por clave" [columnas]="columnas" [filas]="filas()" [clicable]="true"
        [resaltar]="marcar" (elegir)="verHistorial($event)" />
      @if (elegida()) {
        <p class="drill"><strong>Historial de {{ elegida() }}</strong> <button type="button" class="link-button" (click)="elegida.set('')">Cerrar</button></p>
        <app-tabla-reporte id="responsables-historial" [titulo]="'Responsables de ' + elegida()" [columnas]="columnasHistorial" [filas]="filasHistorial()"
          vacio="Esta clave nunca ha tenido responsable." />
      }
    </section>
  `,
  styles: [contadores],
})
export class ResponsablesAuditoria {
  private readonly api = inject(AuditoriaApi);
  // La auditora solo consulta; asignan el jefe general y la jefa de área.
  readonly puedeAsignar = ['JEFA_AREA', 'JEFE_GENERAL'].includes(inject(Session).usuarioActual()?.puesto ?? '');
  readonly datos = signal<Responsable[]>([]);
  readonly historial = signal<PeriodoResponsable[]>([]);
  readonly buscar = signal('');
  readonly elegida = signal('');
  readonly marcar = (f: Fila) => !f['responsable'];
  readonly columnas: Columna[] = [
    { id: 'clave', titulo: 'Clave' }, { id: 'descripcion', titulo: 'Medicamento' }, { id: 'piezas', titulo: 'Piezas en Farmacia', numero: true },
    { id: 'responsable', titulo: 'Responsable' }, { id: 'desde', titulo: 'Desde' }, { id: 'asignadoPor', titulo: 'Lo asignó' },
  ];
  readonly columnasHistorial: Columna[] = [
    { id: 'responsable', titulo: 'Responsable' }, { id: 'desde', titulo: 'Desde' }, { id: 'asignadoPor', titulo: 'Lo asignó' }, { id: 'motivo', titulo: 'Motivo' },
    { id: 'hasta', titulo: 'Hasta' }, { id: 'quitadoPor', titulo: 'Lo quitó' }, { id: 'motivoQuitado', titulo: 'Motivo del cambio' },
  ];
  readonly sinResponsable = computed(() => this.datos().filter((r) => !r.responsable).length);
  readonly filas = computed<Fila[]>(() => {
    const t = this.buscar().trim().toLowerCase();
    return this.datos().filter((r) => !t || `${r.clave} ${r.descripcion} ${r.responsable ?? ''}`.toLowerCase().includes(t))
      .map((r) => ({ ...r, responsable: r.responsable ?? null, desde: dia(r.desde) }));
  });
  readonly filasHistorial = computed<Fila[]>(() => this.historial().map((h) => ({ ...h, desde: fechaHora(h.desde), hasta: h.hasta ? fechaHora(h.hasta) : 'Hoy' })));

  constructor() {
    this.api.get<Responsable[]>('responsables').subscribe({ next: (l) => this.datos.set(l), error: () => {} });
  }

  verHistorial(f: Fila): void {
    this.elegida.set(String(f['clave']));
    this.api.get<PeriodoResponsable[]>('responsables/historial', { clave: String(f['clave']) }).subscribe({ next: (l) => this.historial.set(l), error: () => {} });
  }
}
