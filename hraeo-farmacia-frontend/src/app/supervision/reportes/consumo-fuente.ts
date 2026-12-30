import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { AREAS_ENTREGA, AuditoriaApi, ConsumoFuente, SIN_FUENTE, mesActual, periodoTexto, filtroGuardado } from './auditoria-api';
import { GraficaBarras, sumarPor } from './grafica-barras';
import { Columna, Fila, TablaReporte } from './tabla-reporte';
import { VistaGraficas } from './vista-graficas';

type Agrupar = 'DETALLE' | 'FUENTE' | 'CLAVE' | 'AREA';

// HU62 CA3: cuánto se consumió de cada fuente de financiamiento en un periodo, por clave y por área.
@Component({
  selector: 'app-consumo-fuente',
  imports: [FormsModule, RouterLink, GraficaBarras, TablaReporte, VistaGraficas],
  styleUrls: ['../../almacen/recepcion-almacen/recepcion-comun.css', '../../almacen/despacho/despacho-comun.css', './reportes.css'],
  template: `
    <header class="screen-heading">
      <p class="eyebrow">Auditoría · Solo lectura</p>
      <h1>Consumo por fuente de financiamiento</h1>
      <p>Piezas que Farmacia entregó (menos lo devuelto) según la fuente de cada lote: FONSABI y su subfondo, Entrada UNOPS,
        compra del hospital, traspaso IMSS u otra donación. El recorrido completo de un lote, de Almacén al paciente, está en
        <a routerLink="/supervision/auditoria/trazabilidad">Trazabilidad</a>.</p>
    </header>

    @if (sinFuente() > 0) {
      <div class="message info">
        {{ sinFuente().toLocaleString('es-MX') }} piezas son de lotes <strong>sin fuente identificada</strong> (renglones marcados).
        La fuente se toma de Intelisis cada 6 horas; si un lote sigue así, revisar su entrada en Intelisis.
      </div>
    }

    <section class="card">
      <div class="report-filters">
        <label>Desde <input type="date" [ngModel]="desde()" (ngModelChange)="desde.set($event)" /></label>
        <label>hasta <input type="date" [ngModel]="hasta()" (ngModelChange)="hasta.set($event)" /></label>
        <select [ngModel]="area()" (ngModelChange)="area.set($event)" aria-label="Área">
          <option value="">Todas las áreas</option>
          @for (a of areas; track a[0]) { <option [value]="a[0]">{{ a[1] }}</option> }
        </select>
        <input [ngModel]="clave()" (ngModelChange)="clave.set($event)" placeholder="Clave (opcional)" />
        <select [ngModel]="fuente()" (ngModelChange)="fuente.set($event)" aria-label="Fuente">
          <option value="">Todas las fuentes</option>
          @for (f of fuentes(); track f) { <option [value]="f">{{ f }}</option> }
        </select>
        <select [ngModel]="agrupar()" (ngModelChange)="agrupar.set($event)" aria-label="Agrupar">
          <option value="DETALLE">Por clave, área y fuente</option>
          <option value="FUENTE">Total por fuente</option>
          <option value="CLAVE">Total por clave y fuente</option>
          <option value="AREA">Total por área y fuente</option>
        </select>
        <button type="button" class="export-button" (click)="consultar()" [disabled]="cargando()">{{ cargando() ? 'Consultando…' : 'Consultar' }}</button>
      </div>
      @if (error()) { <div class="message error">{{ error() }}</div> }
      <app-vista-graficas>
<div class="graficas" graficas>
        <app-grafica-barras titulo="Piezas por fuente" [filas]="graficaFuente()" />
        <app-grafica-barras titulo="Piezas por área" [filas]="graficaArea()" />
      </div>
      <app-tabla-reporte id="consumo-fuente" titulo="Consumo por fuente de financiamiento" [periodo]="periodo()"
        [columnas]="columnas()" [filas]="filas()" [resaltar]="marcar" />
</app-vista-graficas>
    </section>
  `,
})
export class ConsumoFuenteReporte {
  private readonly api = inject(AuditoriaApi);
  readonly areas = Object.entries(AREAS_ENTREGA);
  readonly desde = signal(mesActual().desde);
  readonly hasta = signal(mesActual().hasta);
  readonly area = filtroGuardado('consumo-fuente', 'area', '');
  readonly clave = signal('');
  readonly fuente = filtroGuardado('consumo-fuente', 'fuente', '');
  readonly agrupar = filtroGuardado<Agrupar>('consumo-fuente', 'agrupar', 'DETALLE');
  readonly datos = signal<ConsumoFuente[]>([]);
  readonly cargando = signal(false);
  readonly error = signal('');
  readonly periodo = signal('');

  readonly fuentes = computed(() => [...new Set([...this.datos().map((d) => d.fuente), SIN_FUENTE])].sort());
  readonly sinFuente = computed(() => this.datos().filter((d) => d.fuente === SIN_FUENTE).reduce((t, d) => t + d.piezas, 0));
  readonly graficaFuente = computed(() => sumarPor(this.datos(), (d) => d.fuente, (d) => d.piezas));
  readonly graficaArea = computed(() => sumarPor(this.datos(), (d) => AREAS_ENTREGA[d.area] ?? d.area, (d) => d.piezas));
  readonly marcar = (f: Fila) => f['fuente'] === SIN_FUENTE;

  readonly columnas = computed<Columna[]>(() => {
    const piezas: Columna = { id: 'piezas', titulo: 'Piezas', numero: true };
    const fuente: Columna = { id: 'fuente', titulo: 'Fuente' };
    switch (this.agrupar()) {
      case 'FUENTE': return [fuente, { id: 'claves', titulo: 'Claves', numero: true }, piezas];
      case 'CLAVE': return [{ id: 'clave', titulo: 'Clave' }, { id: 'descripcion', titulo: 'Medicamento' }, fuente, piezas];
      case 'AREA': return [{ id: 'area', titulo: 'Área' }, fuente, piezas];
      default: return [{ id: 'clave', titulo: 'Clave' }, { id: 'descripcion', titulo: 'Medicamento' }, { id: 'area', titulo: 'Área' },
        fuente, { id: 'lotes', titulo: 'Lotes', numero: true }, piezas];
    }
  });

  readonly filas = computed<Fila[]>(() => {
    const datos = this.datos().map((d) => ({ ...d, area: AREAS_ENTREGA[d.area] ?? d.area }));
    const modo = this.agrupar();
    if (modo === 'DETALLE') return datos;
    const grupos = new Map<string, { fila: Fila; piezas: number; claves: Set<string> }>();
    for (const d of datos) {
      const llave = modo === 'FUENTE' ? d.fuente : modo === 'CLAVE' ? `${d.clave}|${d.fuente}` : `${d.area}|${d.fuente}`;
      const g = grupos.get(llave) ?? { fila: { clave: d.clave, descripcion: d.descripcion, area: d.area, fuente: d.fuente }, piezas: 0, claves: new Set<string>() };
      g.piezas += d.piezas;
      g.claves.add(d.clave);
      grupos.set(llave, g);
    }
    return [...grupos.values()].map((g): Fila => ({ ...g.fila, piezas: g.piezas, claves: g.claves.size }))
      .sort((a, b) => (modo === 'FUENTE' ? 0 : String(a[modo === 'AREA' ? 'area' : 'clave']).localeCompare(String(b[modo === 'AREA' ? 'area' : 'clave']))) || Number(b['piezas']) - Number(a['piezas']));
  });

  constructor() {
    this.consultar();
  }

  consultar(): void {
    if (!this.desde() || !this.hasta() || this.desde() > this.hasta()) {
      this.error.set('Elige un periodo válido: la fecha inicial no puede ser después de la final.');
      return;
    }
    this.error.set('');
    this.cargando.set(true);
    this.api.get<ConsumoFuente[]>('consumo-fuente', {
      desde: this.desde(), hasta: this.hasta(), area: this.area(), clave: this.clave().trim(), fuente: this.fuente(),
    }).subscribe({
      next: (l) => { this.datos.set(l); this.periodo.set(periodoTexto(this.desde(), this.hasta())); this.cargando.set(false); },
      error: (e) => { this.error.set(e?.error?.mensaje ?? 'No se pudo consultar el reporte.'); this.cargando.set(false); },
    });
  }
}
