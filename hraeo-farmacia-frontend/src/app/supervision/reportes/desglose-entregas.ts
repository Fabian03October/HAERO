import { Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AREAS_ENTREGA, AuditoriaApi, SIN_FUENTE, filtroGuardado, mesActual, periodoTexto } from './auditoria-api';
import { DIMENSIONES, Dimension, Partida, columnasDesglose, desglosar } from './desglose';
import { GraficaBarras, sumarPor } from './grafica-barras';
import { Fila, TablaReporte } from './tabla-reporte';
import { VistaGraficas } from './vista-graficas';

const MAXIMO = 20000;

// Lo que Farmacia entregó, partido por lo que se elija: paciente, receta, clave, lote, fuente, servicio o día. Lo usan Entradas y
// salidas (junta lo que antes eran "Por paciente", "Desglosado" y "Consumo por fuente") y Recetas surtidas.
@Component({
  selector: 'app-desglose-entregas',
  imports: [FormsModule, GraficaBarras, TablaReporte, VistaGraficas],
  styleUrls: ['../../almacen/recepcion-almacen/recepcion-comun.css', '../../almacen/despacho/despacho-comun.css', './reportes.css'],
  template: `
    <div class="report-filters">
      <label>Desde <input type="date" [ngModel]="desde()" (ngModelChange)="desde.set($event)" /></label>
      <label>hasta <input type="date" [ngModel]="hasta()" (ngModelChange)="hasta.set($event)" /></label>
      <button type="button" class="export-button" (click)="consultar()" [disabled]="cargando()">{{ cargando() ? 'Consultando…' : 'Consultar periodo' }}</button>
    </div>
    <div class="report-filters">
      <select [ngModel]="area()" (ngModelChange)="area.set($event)" aria-label="Servicio">
        <option value="">Todos los servicios</option>
        @for (a of areas; track a[0]) { <option [value]="a[0]">{{ a[1] }}</option> }
      </select>
      <select [ngModel]="fuente()" (ngModelChange)="fuente.set($event)" aria-label="Fuente">
        <option value="">Todas las fuentes</option>
        @for (f of fuentes(); track f) { <option [value]="f">{{ f }}</option> }
      </select>
      <input [ngModel]="buscar()" (ngModelChange)="buscar.set($event)" placeholder="Paciente, expediente, receta, clave, medicamento o lote" />
    </div>
    <fieldset class="por">
      <legend>Desglosar por</legend>
      @for (d of dimensiones; track d[0]) {
        <label><input type="checkbox" [checked]="por().includes(d[0])" (change)="alternar(d[0])" /> {{ d[1] }}</label>
      }
    </fieldset>
    @if (error()) { <div class="message error">{{ error() }}</div> }
    @if (recortado()) { <div class="message info">Hay más de 20,000 entregas: solo se tomaron las más recientes, así que los totales están incompletos. Acorta el periodo.</div> }
    <app-vista-graficas>
      <div class="graficas" graficas>
        <app-grafica-barras titulo="Piezas por medicamento" [filas]="porClave()" [series]="serie" etiqueta="clave" detalle="descripcion" />
        <app-grafica-barras titulo="Piezas por fuente de financiamiento" [filas]="porFuente()" inicial="dona" />
        <app-grafica-barras titulo="Piezas por servicio" [filas]="porArea()" inicial="dona" />
        <app-grafica-barras titulo="Pacientes a los que más se les entregó" [filas]="porPaciente()" [series]="serie" etiqueta="paciente" />
      </div>
      <app-tabla-reporte [id]="'desglose-' + por().join('-')" [titulo]="titulo()" [periodo]="periodo()" [columnas]="columnas()" [filas]="filas()"
        [resaltar]="marcar" [vacio]="cargando() ? 'Consultando…' : 'No hay entregas con estos filtros.'" />
    </app-vista-graficas>
  `,
  styles: [`
    .por { display: flex; flex-wrap: wrap; gap: 6px 18px; margin: 0 0 16px; padding: 8px 14px 10px; border: 1px solid var(--color-border-campo); border-radius: 10px; font-size: 13px; }
    .por legend { padding: 0 6px; color: #6f6c68; font-size: 12px; font-weight: 700; }
    .por label { display: inline-flex; gap: 6px; align-items: center; cursor: pointer; }
  `],
})
export class DesgloseEntregas implements OnInit {
  /** Con qué empieza a buscar, p. ej. el lote en el que se dio clic. */
  readonly buscarInicial = input('');
  readonly desdeInicial = input('');
  readonly hastaInicial = input('');
  private readonly api = inject(AuditoriaApi);
  readonly areas = Object.entries(AREAS_ENTREGA);
  readonly dimensiones = DIMENSIONES;
  readonly serie = [{ id: 'piezas', titulo: 'Piezas' }];
  readonly desde = signal(mesActual().desde);
  readonly hasta = signal(mesActual().hasta);
  readonly area = signal('');
  readonly fuente = signal('');
  readonly buscar = signal('');
  readonly por = filtroGuardado<Dimension[]>('desglose', 'por', ['paciente', 'clave']);
  readonly datos = signal<Partida[]>([]);
  readonly cargando = signal(false);
  readonly recortado = signal(false);
  readonly error = signal('');
  readonly periodo = signal('');
  readonly marcar = (f: Fila) => f['fuente'] === SIN_FUENTE;

  readonly fuentes = computed(() => [...new Set(this.datos().map((d) => d.fuente))].sort((a, b) => a.localeCompare(b)));
  private readonly elegidas = computed(() => {
    const t = this.buscar().trim().toLowerCase();
    return this.datos().filter((p) => (!this.area() || p.area === this.area()) && (!this.fuente() || p.fuente === this.fuente())
      && (!t || `${p.paciente} ${p.expediente ?? ''} ${p.receta} ${p.clave} ${p.descripcion} ${p.lote}`.toLowerCase().includes(t)));
  });
  readonly porClave = computed(() => desglosar(this.elegidas(), ['clave']));
  readonly porPaciente = computed(() => desglosar(this.elegidas(), ['paciente']));
  readonly porFuente = computed(() => sumarPor(this.elegidas(), (p) => p.fuente, (p) => p.piezas));
  readonly porArea = computed(() => sumarPor(this.elegidas(), (p) => AREAS_ENTREGA[p.area] ?? p.area, (p) => p.piezas));
  readonly columnas = computed(() => columnasDesglose(this.por()));
  readonly filas = computed(() => (this.elegidas().length ? desglosar(this.elegidas(), this.por()) : []));
  readonly titulo = computed(() => ['Entregas por ' + DIMENSIONES.filter((d) => this.por().includes(d[0])).map((d) => d[1].toLowerCase()).join(', '),
    AREAS_ENTREGA[this.area()], this.fuente(), this.buscar().trim()].filter(Boolean).join(' · '));

  ngOnInit(): void {
    if (this.desdeInicial()) this.desde.set(this.desdeInicial());
    if (this.hastaInicial()) this.hasta.set(this.hastaInicial());
    this.buscar.set(this.buscarInicial());
    this.consultar();
  }

  alternar(d: Dimension): void {
    const nuevas = this.por().includes(d) ? this.por().filter((x) => x !== d) : [...this.por(), d];
    // Al menos una; sin ninguna solo quedaría el total.
    if (nuevas.length) this.por.set(nuevas);
    else this.por.set([...this.por()]);
  }

  consultar(): void {
    if (!this.desde() || !this.hasta() || this.desde() > this.hasta()) {
      this.error.set('Elige un periodo válido: la fecha inicial no puede ser después de la final.');
      return;
    }
    this.error.set('');
    this.cargando.set(true);
    const periodo = { desde: this.desde(), hasta: this.hasta() };
    this.api.get<Partida[]>('pacientes/desglose', periodo).subscribe({
      next: (l) => {
        this.datos.set(l);
        this.recortado.set(l.length >= MAXIMO);
        this.periodo.set(periodoTexto(periodo.desde, periodo.hasta));
        if (this.fuente() && !this.fuentes().includes(this.fuente())) this.fuente.set('');
        this.cargando.set(false);
      },
      error: (e) => { this.error.set(e?.error?.mensaje ?? 'No se pudieron consultar las entregas.'); this.cargando.set(false); },
    });
  }
}
