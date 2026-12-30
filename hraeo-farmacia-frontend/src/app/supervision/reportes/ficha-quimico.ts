import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute } from '@angular/router';
import { forkJoin } from 'rxjs';
import { PUESTO_ETIQUETA, Puesto } from '../../admin/usuarios-api';
import { AuditoriaApi, periodoTexto } from './auditoria-api';
import { COLUMNAS_MOVIMIENTOS, Movimiento, filaMovimiento } from './bitacora';
import { GraficaBarras, sumarPor } from './grafica-barras';
import { Columna, Fila, TablaReporte } from './tabla-reporte';
import { VistaGraficas } from './vista-graficas';
import { CATEGORIA, GRAVEDAD, fechaHora, contadores, Caso, Alerta, Persona, hace } from './auditoria-comun';

interface Ficha {
  id: number; nombre: string; usuario: string; rol: string; puesto: string | null; turno: string | null; activo: boolean; ultimoAcceso: string | null;
  alta: string | null; clavesACargo: number; surtidos: number; piezasSurtidas: number; devolucionesHechas: number; bajas: Record<string, number>;
  entradasDirectas: number; cambiosFecha: number; conteos: number; conteosConDiferencia: number;
}

// Ficha por químico: todo lo que hizo una persona en un periodo, para llamarla a auditoría sabiendo qué pasó.
@Component({
  selector: 'app-ficha-quimico',
  imports: [FormsModule, GraficaBarras, TablaReporte, VistaGraficas],
  styleUrls: ['../../almacen/recepcion-almacen/recepcion-comun.css', '../../almacen/despacho/despacho-comun.css', './reportes.css'],
  template: `
    <header class="screen-heading">
      <p class="eyebrow">Auditoría · Solo lectura</p>
      <h1>Ficha por químico</h1>
      <p>Todo lo de una persona en el periodo: quién es, cuánto surtió, sus errores e irregularidades, sus alertas y cada movimiento
        con qué, cuándo, dónde y por qué.</p>
    </header>
    <section class="card">
      <div class="report-filters">
        <select [ngModel]="usuario()" (ngModelChange)="usuario.set($event)" aria-label="Persona">
          <option [ngValue]="null">Elige a la persona</option>
          @for (p of personas(); track p.id) { <option [ngValue]="p.id">{{ p.nombre }} ({{ p.area === 'ALMACEN' ? 'Almacén' : p.area === 'FARMACIA' ? 'Farmacia' : p.area }})</option> }
        </select>
        <label>Desde <input type="date" [ngModel]="desde()" (ngModelChange)="desde.set($event)" /></label>
        <label>hasta <input type="date" [ngModel]="hasta()" (ngModelChange)="hasta.set($event)" /></label>
        <button type="button" class="export-button" (click)="consultar()" [disabled]="!usuario() || cargando()">{{ cargando() ? 'Consultando…' : 'Consultar' }}</button>
      </div>
      @if (error()) { <div class="message error">{{ error() }}</div> }
    </section>
    @if (ficha(); as f) {
      <section class="card ficha">
        <h2>{{ f.nombre }} <small>({{ f.usuario }})</small></h2>
        <div class="counters-row">
          <span>Puesto: <strong>{{ f.puesto ? puestos[$any(f.puesto)] ?? f.puesto : '—' }}</strong></span>
          <span>Turno: <strong>{{ f.turno ? f.turno.toLowerCase() : 'sin capturar' }}</strong></span>
          <span>{{ f.activo ? 'Activo' : 'Dado de baja' }}</span>
          <span>Último acceso: <strong>{{ f.ultimoAcceso ? fh(f.ultimoAcceso) : 'nunca' }}</strong></span>
          <span>Claves a su cargo: <strong>{{ f.clavesACargo }}</strong></span>
        </div>
        <div class="counters-row">
          <span>Surtidos: <strong>{{ f.surtidos }}</strong> ({{ f.piezasSurtidas.toLocaleString('es-MX') }} piezas)</span>
          <span>Errores: <strong>{{ errores() }}</strong></span>
          <span>Irregularidades: <strong>{{ irregularidades() }}</strong></span>
          <span>Surtió de más (por revisar): <strong>{{ porRevisar() }}</strong></span>
          <span>Devoluciones que registró: <strong>{{ f.devolucionesHechas }}</strong></span>
          <span>Cambios de fecha: <strong>{{ f.cambiosFecha }}</strong></span>
          <span>Entradas directas: <strong>{{ f.entradasDirectas }}</strong></span>
          <span>Conteos: <strong>{{ f.conteos }}</strong> ({{ f.conteosConDiferencia }} no cuadran)</span>
          @for (b of bajas(); track b[0]) { <span>Bajas por {{ b[0].toLowerCase() }}: <strong>{{ b[1] }}</strong></span> }
        </div>
      </section>
      <section class="card">
        <app-vista-graficas>
<div class="graficas" graficas>
          <app-grafica-barras titulo="Qué hizo en el periodo" [filas]="graficaTipo()" />
          <app-grafica-barras titulo="Sus errores e irregularidades" [filas]="graficaCasos()" />
        </div>
        <app-tabla-reporte id="ficha-alertas" [titulo]="'Alertas de ' + f.nombre" [periodo]="'Últimos 30 días'" [columnas]="columnasAlertas"
          [filas]="filasAlertas()" vacio="Sin alertas activas." />
        <app-tabla-reporte id="ficha-casos" [titulo]="'Errores e irregularidades de ' + f.nombre" [periodo]="periodo()" [columnas]="columnasCasos"
          [filas]="filasCasos()" vacio="Sin errores ni irregularidades." />
        <app-tabla-reporte id="ficha-movimientos" [titulo]="'Movimientos de ' + f.nombre" [periodo]="periodo()" [columnas]="columnasMovimientos"
          [filas]="filasMovimientos()" vacio="Sin movimientos en el periodo." />
</app-vista-graficas>
        @if (recortado()) { <p><small>Se muestran los primeros 20,000 movimientos; acorta el periodo para ver todos.</small></p> }
      </section>
    }
  `,
  styles: [contadores, `.ficha h2 { margin: 0 0 8px; }`],
})
export class FichaQuimico {
  private readonly api = inject(AuditoriaApi);
  readonly puestos: Record<string, string> = PUESTO_ETIQUETA as Record<Puesto, string>;
  readonly fh = fechaHora;
  readonly personas = signal<Persona[]>([]);
  readonly usuario = signal<number | null>(null);
  readonly desde = signal(hace(30));
  readonly hasta = signal(new Date().toLocaleDateString('en-CA'));
  readonly ficha = signal<Ficha | null>(null);
  readonly casos = signal<Caso[]>([]);
  readonly movimientos = signal<Movimiento[]>([]);
  readonly recortado = signal(false);
  readonly alertas = signal<Alerta[]>([]);
  readonly cargando = signal(false);
  readonly error = signal('');
  readonly periodo = signal('');
  readonly columnasAlertas: Columna[] = [
    { id: 'gravedad', titulo: 'Gravedad' }, { id: 'titulo', titulo: 'Alerta' }, { id: 'detalle', titulo: 'Detalle' }, { id: 'clave', titulo: 'Clave' },
    { id: 'lote', titulo: 'Lote' }, { id: 'folio', titulo: 'Folio' }, { id: 'fecha', titulo: 'Cuándo' }, { id: 'seguimiento', titulo: 'Seguimiento' },
  ];
  readonly columnasCasos: Columna[] = [
    { id: 'fecha', titulo: 'Cuándo' }, { id: 'categoria', titulo: 'Qué es' }, { id: 'tipo', titulo: 'Qué pasó' },
    { id: 'clave', titulo: 'Clave' }, { id: 'lote', titulo: 'Lote' }, { id: 'motivo', titulo: 'Motivo' }, { id: 'folio', titulo: 'Folio' },
  ];
  readonly columnasMovimientos = COLUMNAS_MOVIMIENTOS.filter((c) => c.id !== 'usuario');
  readonly errores = computed(() => this.casos().filter((c) => c.categoria === 'ERROR').length);
  readonly irregularidades = computed(() => this.casos().filter((c) => c.categoria === 'IRREGULARIDAD').length);
  readonly porRevisar = computed(() => this.casos().filter((c) => c.categoria === 'REVISAR').length);
  readonly bajas = computed(() => Object.entries(this.ficha()?.bajas ?? {}));
  readonly filasAlertas = computed<Fila[]>(() => this.alertas().filter((a) => a.quien === this.ficha()?.nombre).map((a) => ({
    gravedad: GRAVEDAD[a.gravedad], titulo: a.titulo, detalle: a.detalle, clave: a.clave, lote: a.lote, folio: a.folio,
    fecha: fechaHora(a.fecha), seguimiento: a.revision ? `${a.revision.resultado} · ${a.revision.usuario}` : 'Por revisar',
  })));
  readonly filasCasos = computed<Fila[]>(() => this.casos().map((c) => ({ ...c, fecha: fechaHora(c.fecha), categoria: CATEGORIA[c.categoria] ?? c.categoria })));
  readonly graficaTipo = computed(() => sumarPor(this.movimientos(), (m) => m.tipo));
  readonly graficaCasos = computed(() => sumarPor(this.casos(), (c) => c.tipo));
  readonly filasMovimientos = computed<Fila[]>(() => this.movimientos().map(filaMovimiento));

  constructor() {
    const id = Number(inject(ActivatedRoute).snapshot.queryParamMap.get('usuario'));
    this.api.get<Persona[]>('bitacora/personas').subscribe({ next: (l) => this.personas.set(l), error: () => {} });
    if (id) {
      this.usuario.set(id);
      this.consultar();
    }
  }

  consultar(): void {
    const id = this.usuario();
    if (!id) return;
    this.error.set('');
    this.cargando.set(true);
    const periodo = { desde: this.desde(), hasta: this.hasta() };
    forkJoin([
      this.api.get<Ficha>(`quimicos/${id}/ficha`, periodo),
      this.api.get<Caso[]>('errores/casos', { ...periodo, usuario: String(id) }),
      this.api.get<{ movimientos: Movimiento[]; recortado: boolean }>('bitacora', { ...periodo, usuario: String(id) }),
      this.api.get<Alerta[]>('alertas'),
    ]).subscribe({
      next: ([f, c, m, a]) => {
        this.ficha.set(f);
        this.casos.set(c);
        this.movimientos.set(m.movimientos);
        this.recortado.set(m.recortado);
        this.alertas.set(a);
        this.periodo.set(periodoTexto(this.desde(), this.hasta()));
        this.cargando.set(false);
      },
      error: (e) => { this.error.set(e?.error?.mensaje ?? 'No se pudo consultar la ficha.'); this.cargando.set(false); },
    });
  }
}
