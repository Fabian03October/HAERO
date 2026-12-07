import { Component, inject, signal } from '@angular/core';
import { ActivatedRoute } from '@angular/router';
import { mensajeDeError } from '../../almacen/almacen-api';
import { forkJoin, of } from 'rxjs';
import { HojaIndicaciones, HospitalizacionApi, llaveIndicacion } from '../hospitalizacion-api';
import { pdfIndicaciones } from './indicaciones-pdf';

// "Indicaciones médicas del día" (lo que entra al carrito de hoy), con el mismo acomodo que la que imprime Intelisis (sin logos por
// ahora). Una hoja por paciente; se abre en otra pestaña y manda a imprimir sola.
// ?central=CE-HCLIN&ingresos=1,2 (sin ingresos: todos los del área); &dia=2026-11-20 para un día anterior.
// &sel={"123":["clave|folio",…]}: esos pacientes salen solo con las indicaciones marcadas (de cualquier día, en una hoja).
@Component({
  selector: 'app-imprimir-indicaciones',
  templateUrl: './imprimir-indicaciones.html',
  styleUrl: './imprimir.css',
})
export class ImprimirIndicaciones {
  private readonly api = inject(HospitalizacionApi);
  readonly hojas = signal<HojaIndicaciones[]>([]);
  readonly cargando = signal(true);
  readonly error = signal('');
  // Elegir qué indicaciones salen en la hoja (las desmarcadas no se imprimen): idIngreso → índices desmarcados.
  readonly elegir: boolean;
  // Reimpresión de un día anterior: solo lo de ese día. Hoy: todo lo activo.
  readonly diaAnterior: boolean;
  // Todas las indicaciones de la estancia (activas y suspendidas).
  readonly desdeIngreso: boolean;
  readonly fuera = signal<Set<string>>(new Set());

  constructor() {
    const parametros = inject(ActivatedRoute).snapshot.queryParamMap;
    this.elegir = parametros.get('elegir') === '1';
    const hoy = new Date();
    const hoyIso = `${hoy.getFullYear()}-${String(hoy.getMonth() + 1).padStart(2, '0')}-${String(hoy.getDate()).padStart(2, '0')}`;
    this.diaAnterior = !!parametros.get('dia') && parametros.get('dia')! < hoyIso;
    const ingresos = (parametros.get('ingresos') ?? '').split(',').filter(Boolean).map(Number);
    this.desdeIngreso = parametros.get('desdeIngreso') === '1';
    const central = parametros.get('central') ?? '';
    const sel: Record<string, string[]> = JSON.parse(parametros.get('sel') ?? '{}');
    const conSel = Object.keys(sel).map(Number);
    // Con marcadas y sin pacientes completos, solo se piden las marcadas (sin ingresos el backend daría toda el área).
    const completas = conSel.length && !ingresos.length ? of([]) : this.api.indicaciones(central, ingresos, parametros.get('dia') ?? undefined, this.desdeIngreso);
    const marcadas = conSel.length ? this.api.indicaciones(central, conSel, undefined, true) : of([]);
    forkJoin([completas, marcadas]).subscribe({
      next: ([deHoy, deSel]) => {
        const solo = (h: HojaIndicaciones): HojaIndicaciones => {
          const llaves = new Set(sel[h.idIngreso] ?? []);
          const dentro = (m: HojaIndicaciones['medicamentosPorHorario'][number]) => llaves.has(llaveIndicacion(m.clave, m.descripcion, m.folio));
          return { ...h, medicamentosPorHorario: h.medicamentosPorHorario.filter(dentro), medicamentosPorInfusion: h.medicamentosPorInfusion.filter(dentro) };
        };
        const hojas = [...deHoy.filter((h) => !conSel.includes(h.idIngreso)), ...deSel.map(solo)].sort((a, b) => a.cama.localeCompare(b.cama));
        this.hojas.set(hojas);
        this.cargando.set(false);
        if (hojas.length && !this.elegir) this.imprimir();
      },
      error: (error) => {
        this.cargando.set(false);
        this.error.set(mensajeDeError(error, 'No se pudieron preparar las indicaciones.'));
      },
    });
  }

  llave(hoja: number, tipo: 'h' | 'i', i: number): string {
    return `${hoja}-${tipo}-${i}`;
  }

  alternar(llave: string): void {
    this.fuera.update((s) => {
      const nuevo = new Set(s);
      if (!nuevo.delete(llave)) nuevo.add(llave);
      return nuevo;
    });
  }

  marcarTodas(hoja: HojaIndicaciones, todas: boolean): void {
    const llaves = [...hoja.medicamentosPorHorario.map((_, i) => this.llave(hoja.idIngreso, 'h', i)),
      ...hoja.medicamentosPorInfusion.map((_, i) => this.llave(hoja.idIngreso, 'i', i))];
    this.fuera.update((s) => {
      const nuevo = new Set(s);
      for (const l of llaves) todas ? nuevo.delete(l) : nuevo.add(l);
      return nuevo;
    });
  }

  /** Se imprime como PDF: el acomodo queda fijo (sin hojas recorridas) y el visor de PDF abre la ventana de imprimir. */
  imprimir(): void {
    const titulo = this.desdeIngreso ? 'INDICACIONES MÉDICAS DESDE EL INGRESO' : this.diaAnterior ? 'INDICACIONES MÉDICAS DEL DÍA' : 'INDICACIONES MÉDICAS ACTIVAS';
    const doc = pdfIndicaciones(this.hojas(), titulo, (v) => this.fechaLarga(v), (v) => this.fechaCorta(v),
      (h, tipo, i) => !this.fuera().has(this.llave(h.idIngreso, tipo, i)));
    doc.autoPrint();
    window.location.replace(doc.output('bloburl').toString());
  }

  // "miércoles, 29 julio 2026 06:30"
  fechaLarga(valor: string): string {
    const fecha = new Date(valor);
    const dia = fecha.toLocaleDateString('es-MX', { weekday: 'long', day: '2-digit', month: 'long', year: 'numeric' }).replace(/ de /g, ' ');
    return `${dia} ${fecha.toLocaleTimeString('es-MX', { hour: '2-digit', minute: '2-digit', hour12: false })}`;
  }

  fechaCorta(valor: string | null): string {
    if (!valor) return '';
    const [anio, mes, dia] = valor.slice(0, 10).split('-');
    return `${dia}/${mes}/${anio.slice(2)}`;
  }
}
