import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { AuditoriaApi, mesActual, periodoTexto } from './auditoria-api';
import { AZUL, DORADO, GUINDA, GraficaBarras, Serie } from './grafica-barras';
import { Columna, Fila, TablaReporte } from './tabla-reporte';
import { VistaGraficas } from './vista-graficas';
import { CATEGORIA, fechaHora, contadores, ErroresQuimico, Caso, Alerta } from './auditoria-comun';

// Errores por químico: cuántas veces se equivocó cada uno contra lo que surtió; clic = sus casos.
@Component({
  selector: 'app-errores-quimicos',
  imports: [FormsModule, RouterLink, GraficaBarras, TablaReporte, VistaGraficas],
  styleUrls: ['../../almacen/recepcion-almacen/recepcion-comun.css', '../../almacen/despacho/despacho-comun.css', './reportes.css'],
  template: `
    <header class="screen-heading">
      <p class="eyebrow">Auditoría · Solo lectura</p>
      <h1>Errores por químico</h1>
      <p><strong>Errores</strong>: lo que se hizo mal y se tuvo que corregir: devoluciones o cancelaciones por error (se le cuentan a quien
        surtió, aunque las corrigiera otra persona) y correcciones de lote. <strong>Irregularidades</strong>: lo capturado en un día distinto al
        que pasó (surtidos capturados después, bajas y hojas de baja de otro día). Se marca a quien llega a 5 errores en el periodo.
        <strong>Surtió de más</strong>: en Hospitalización entregó más piezas de las que indicó el médico ese día. No cuenta como error: puede ser una
        urgencia, una pieza rota o un cambio de dosis. Si la indicación no trae dosis o frecuencia, o viene en ml, no se puede calcular y no sale.
        Da clic en una persona para ver cada caso.</p>
    </header>
    <section class="card">
      <div class="report-filters">
        <label>Desde <input type="date" [ngModel]="desde()" (ngModelChange)="desde.set($event)" /></label>
        <label>hasta <input type="date" [ngModel]="hasta()" (ngModelChange)="hasta.set($event)" /></label>
        <button type="button" class="export-button" (click)="consultar()">Consultar</button>
      </div>
      @if (error()) { <div class="message error">{{ error() }}</div> }
      <app-vista-graficas>
<div graficas><app-grafica-barras titulo="Errores, irregularidades y por revisar, por persona" [filas]="filas()" [series]="series" etiqueta="usuario"
        [clicable]="true" (elegir)="verCasos($event)" /></div>
      <app-tabla-reporte id="errores-quimicos" titulo="Errores por químico" [periodo]="periodo()" [columnas]="columnas" [filas]="filas()"
        [clicable]="true" [resaltar]="marcar" (elegir)="verCasos($event)" vacio="Nadie surtió ni tuvo errores en este periodo." />
</app-vista-graficas>
      @if (elegido()) {
        <p class="drill"><strong>Casos de {{ elegido() }}</strong>
          <a [routerLink]="['/supervision/auditoria/ficha']" [queryParams]="{ usuario: elegidoId() }">Ver su ficha completa</a>
          <button type="button" class="link-button" (click)="elegido.set('')">Cerrar</button></p>
        <app-tabla-reporte id="errores-casos" [titulo]="'Errores e irregularidades de ' + elegido()" [periodo]="periodo()" [columnas]="columnasCasos"
          [filas]="filasCasos()" vacio="Sin errores ni irregularidades." />
      }
    </section>
  `,
  styles: [contadores],
})
export class ErroresQuimicos {
  private readonly api = inject(AuditoriaApi);
  readonly desde = signal(mesActual().desde);
  readonly hasta = signal(mesActual().hasta);
  readonly datos = signal<ErroresQuimico[]>([]);
  readonly casos = signal<Caso[]>([]);
  readonly elegido = signal('');
  readonly elegidoId = signal<number | null>(null);
  readonly error = signal('');
  readonly periodo = signal('');
  readonly marcar = (f: Fila) => f['alerta'] === 'Sí';
  readonly series: Serie[] = [{ id: 'errores', titulo: 'Errores', color: GUINDA }, { id: 'irregularidades', titulo: 'Irregularidades', color: DORADO },
    { id: 'porRevisar', titulo: 'Surtió de más (por revisar)', color: AZUL }];
  readonly columnas: Columna[] = [
    { id: 'usuario', titulo: 'Químico' }, { id: 'surtidos', titulo: 'Surtidos', numero: true }, { id: 'errores', titulo: 'Errores', numero: true },
    { id: 'porcentaje', titulo: '% de error' }, { id: 'irregularidades', titulo: 'Irregularidades', numero: true },
    { id: 'porRevisar', titulo: 'Surtió de más (por revisar)', numero: true },
    { id: 'detalle', titulo: 'De qué tipo' }, { id: 'alerta', titulo: 'Alerta' },
  ];
  readonly columnasCasos: Columna[] = [
    { id: 'fecha', titulo: 'Cuándo' }, { id: 'categoria', titulo: 'Qué es' }, { id: 'tipo', titulo: 'Qué pasó' },
    { id: 'clave', titulo: 'Clave' }, { id: 'lote', titulo: 'Lote' }, { id: 'motivo', titulo: 'Motivo' }, { id: 'folio', titulo: 'Folio' },
  ];
  readonly filas = computed<Fila[]>(() => this.datos().map((q) => ({
    usuarioId: q.usuarioId, usuario: q.usuario, surtidos: q.surtidos, errores: q.errores, irregularidades: q.irregularidades, porRevisar: q.porRevisar,
    porcentaje: `${q.porcentaje} %`, detalle: Object.entries(q.porTipo).map(([t, n]) => `${t}: ${n}`).join(' · ') || null,
    alerta: q.alerta ? 'Sí' : null,
  })));
  readonly filasCasos = computed<Fila[]>(() => this.casos().map((c) => ({
    ...c, fecha: fechaHora(c.fecha), categoria: CATEGORIA[c.categoria] ?? c.categoria,
  })));

  constructor() {
    this.consultar();
  }

  consultar(): void {
    this.error.set('');
    this.elegido.set('');
    this.api.get<ErroresQuimico[]>('errores', { desde: this.desde(), hasta: this.hasta() }).subscribe({
      next: (l) => { this.datos.set(l); this.periodo.set(periodoTexto(this.desde(), this.hasta())); },
      error: (e) => this.error.set(e?.error?.mensaje ?? 'No se pudo consultar.'),
    });
  }

  verCasos(f: Fila): void {
    this.elegido.set(String(f['usuario']));
    this.elegidoId.set(Number(f['usuarioId']));
    this.api.get<Caso[]>('errores/casos', { desde: this.desde(), hasta: this.hasta(), usuario: String(f['usuarioId']) })
      .subscribe({ next: (l) => this.casos.set(l), error: (e) => this.error.set(e?.error?.mensaje ?? 'No se pudieron consultar los casos.') });
  }
}
