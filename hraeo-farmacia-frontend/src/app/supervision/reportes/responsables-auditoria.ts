import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AuditoriaApi } from './auditoria-api';
import { Columna, Fila, TablaReporte } from './tabla-reporte';
import { ConteoRegistrado, ResponsablesApi } from '../../farmacia/responsables/responsables-api';
import { fechaHora, dia, contadores } from './auditoria-comun';

interface Responsable { clave: string; descripcion: string; piezas: number; responsable: string | null; desde: string | null; asignadoPor: string | null }
interface PeriodoResponsable { responsable: string; desde: string; asignadoPor: string; motivo: string | null; hasta: string | null; quitadoPor: string | null; motivoQuitado: string | null }

// Responsables por clave: quién responde hoy por cada clave con existencia y, al dar clic, quién lo hizo antes y desde/hasta cuándo.
@Component({
  selector: 'app-responsables-auditoria',
  imports: [FormsModule, TablaReporte],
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
      </div>
      <app-tabla-reporte id="responsables-auditoria" titulo="Responsables por clave" [columnas]="columnas" [filas]="filas()" [clicable]="true"
        [resaltar]="marcar" (elegir)="verHistorial($event)" />
      @if (elegida()) {
        <p class="drill"><strong>Historial de {{ elegida() }}</strong> <button type="button" class="link-button" (click)="elegida.set('')">Cerrar</button></p>
        <app-tabla-reporte id="responsables-historial" [titulo]="'Responsables de ' + elegida()" [columnas]="columnasHistorial" [filas]="filasHistorial()"
          vacio="Esta clave nunca ha tenido responsable." />
      }
    </section>
    <section class="card">
      <p>Conteos de los químicos (últimos 30 días). Cuentan a ciegas: ellos no ven lo que dice el sistema ni la diferencia, solo Auditoría.
        Los que no cuadran también salen en Alertas de auditoría.</p>
      <label><input type="checkbox" [ngModel]="soloDiferencias()" (ngModelChange)="soloDiferencias.set($event)" /> Solo los que no cuadran</label>
      <app-tabla-reporte id="conteos-auditoria" titulo="Conteos de los químicos" [columnas]="columnasConteos" [filas]="filasConteos()"
        [resaltar]="marcarConteo" vacio="Ningún químico ha contado en estos días." />
    </section>
  `,
  styles: [contadores],
})
export class ResponsablesAuditoria {
  private readonly api = inject(AuditoriaApi);
  readonly datos = signal<Responsable[]>([]);
  readonly historial = signal<PeriodoResponsable[]>([]);
  readonly conteos = signal<ConteoRegistrado[]>([]);
  readonly soloDiferencias = signal(false);
  readonly marcarConteo = (f: Fila) => Number(f['diferencia']) < 0;
  readonly columnasConteos: Columna[] = [
    { id: 'dia', titulo: 'Día' }, { id: 'quimico', titulo: 'Químico' }, { id: 'clave', titulo: 'Clave' }, { id: 'lote', titulo: 'Lote' },
    { id: 'estante', titulo: 'Estante' }, { id: 'numero', titulo: 'Conteo' }, { id: 'cantidad', titulo: 'Contó', numero: true },
    { id: 'sistema', titulo: 'Sistema', numero: true }, { id: 'diferencia', titulo: 'Diferencia', numero: true }, { id: 'registradoEn', titulo: 'Registrado' },
  ];
  readonly filasConteos = computed<Fila[]>(() => this.conteos().filter((c) => !this.soloDiferencias() || c.cantidad !== c.sistema)
    .map((c) => ({ ...c, dia: dia(c.dia), diferencia: c.cantidad - c.sistema, registradoEn: fechaHora(c.registradoEn) })));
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
    inject(ResponsablesApi).conteos().subscribe({ next: (l) => this.conteos.set(l), error: () => {} });
  }

  verHistorial(f: Fila): void {
    this.elegida.set(String(f['clave']));
    this.api.get<PeriodoResponsable[]>('responsables/historial', { clave: String(f['clave']) }).subscribe({ next: (l) => this.historial.set(l), error: () => {} });
  }
}
