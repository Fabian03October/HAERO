import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AuditoriaApi } from './auditoria-api';
import { Columna, Fila, TablaReporte } from './tabla-reporte';
import { ConteoRegistrado, ResponsablesApi } from '../../farmacia/responsables/responsables-api';
import { fechaHora, dia, hace } from './auditoria-comun';

interface ConteoDelDia { dia: string; quimico: string; lotesContados: number; respuesta: 'DESPUES' | 'HOY_NO' | null; motivo: string | null; contestadoEn: string | null }

// Quién contó sus claves, quién no y por qué, y lo contado contra el sistema.
@Component({
  selector: 'app-conteos-quimicos',
  imports: [FormsModule, TablaReporte],
  styleUrls: ['../../almacen/recepcion-almacen/recepcion-comun.css', '../../almacen/despacho/despacho-comun.css', './reportes.css'],
  template: `
    <header class="screen-heading">
      <p class="eyebrow">Personal · Solo lectura</p>
      <h1>Quién contó</h1>
      <p>Qué químicos contaron las claves a su cargo, quiénes no y por qué, y si lo contado cuadra con el sistema.</p>
    </header>
    <section class="card">
      <p>Quién contó y quién no (últimos 30 días). Contar es opcional y el motivo también. "No contestó" es quien surtió ese día, tenía claves a su
        cargo y no contó ni respondió; quien no surtió no aparece, porque pudo ser su descanso.</p>
      <label><input type="checkbox" [ngModel]="soloSinContar()" (ngModelChange)="soloSinContar.set($event)" /> Solo los que no contaron</label>
      <app-tabla-reporte id="conteo-por-dia" titulo="Quién contó sus claves" [columnas]="columnasDias" [filas]="filasDias()"
        vacio="Nadie ha contado ni contestado en estos días. Los químicos necesitan tener claves asignadas." />
    </section>
    <section class="card">
      <p>Conteos de los químicos (últimos 30 días). Cuentan a ciegas: ellos no ven lo que dice el sistema ni la diferencia, solo Auditoría.
        Los que no cuadran también salen en Alertas de auditoría.</p>
      <label><input type="checkbox" [ngModel]="soloDiferencias()" (ngModelChange)="soloDiferencias.set($event)" /> Solo los que no cuadran</label>
      <app-tabla-reporte id="conteos-auditoria" titulo="Conteos de los químicos" [columnas]="columnasConteos" [filas]="filasConteos()"
        [resaltar]="marcarConteo" vacio="Ningún químico ha contado en estos días." />
    </section>
  `,
})
export class ConteosQuimicos {
  private readonly api = inject(AuditoriaApi);
  readonly conteos = signal<ConteoRegistrado[]>([]);
  readonly dias = signal<ConteoDelDia[]>([]);
  readonly soloSinContar = signal(false);
  readonly columnasDias: Columna[] = [
    { id: 'dia', titulo: 'Día' }, { id: 'quimico', titulo: 'Químico' }, { id: 'estado', titulo: 'Conteo' }, { id: 'motivo', titulo: 'Motivo' },
    { id: 'contestadoEn', titulo: 'Contestó' }, { id: 'lotesContados', titulo: 'Lotes contados', numero: true },
  ];
  readonly filasDias = computed<Fila[]>(() => this.dias().filter((d) => !this.soloSinContar() || !d.lotesContados).map((d) => ({
    ...d, dia: dia(d.dia), contestadoEn: fechaHora(d.contestadoEn),
    estado: d.lotesContados ? 'Contó' : d.respuesta === 'HOY_NO' ? 'Dijo que hoy no' : d.respuesta === 'DESPUES' ? 'Dijo que después y no contó' : 'No contestó',
  })));
  readonly soloDiferencias = signal(false);
  readonly marcarConteo = (f: Fila) => Number(f['diferencia']) < 0;
  readonly columnasConteos: Columna[] = [
    { id: 'dia', titulo: 'Día' }, { id: 'quimico', titulo: 'Químico' }, { id: 'clave', titulo: 'Clave' }, { id: 'lote', titulo: 'Lote' },
    { id: 'estante', titulo: 'Estante' }, { id: 'numero', titulo: 'Conteo' }, { id: 'cantidad', titulo: 'Contó', numero: true },
    { id: 'sistema', titulo: 'Sistema', numero: true }, { id: 'diferencia', titulo: 'Diferencia', numero: true }, { id: 'registradoEn', titulo: 'Registrado' },
  ];
  readonly filasConteos = computed<Fila[]>(() => this.conteos().filter((c) => !this.soloDiferencias() || c.cantidad !== c.sistema)
    .map((c) => ({ ...c, dia: dia(c.dia), diferencia: c.cantidad - c.sistema, registradoEn: fechaHora(c.registradoEn) })));

  constructor() {
    this.api.get<ConteoDelDia[]>('responsables/conteo-por-dia', { desde: hace(30), hasta: hace(0) }).subscribe({ next: (l) => this.dias.set(l), error: () => {} });
    inject(ResponsablesApi).conteos().subscribe({ next: (l) => this.conteos.set(l), error: () => {} });
  }
}
