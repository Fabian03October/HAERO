import { Component, inject, signal } from '@angular/core';
import { ActivatedRoute } from '@angular/router';
import { Observable, forkJoin, map } from 'rxjs';
import { mensajeDeError } from '../../almacen/almacen-api';
import { HojaBaja, HospitalizacionApi } from '../hospitalizacion-api';

// Hoja de baja propia de SICOMED con el acomodo del "Consumo Farmacia" de Intelisis. Se abre en otra
// pestaña y manda a imprimir sola.
// ?central=CE-HCLIN&dia=2026-07-29&ingreso=123: hojas por paciente (detalle en SICOMED).
// ?central=CE-HCLIN&volumen=1&folio=4: baja por volumen del área, la que se captura en Intelisis.
// ?entrega=123: la hoja de una entrega de Ventanilla.
// Día, ingreso y folio son opcionales.
@Component({
  selector: 'app-imprimir-bajas',
  templateUrl: './imprimir-bajas.html',
  styleUrl: './imprimir.css',
})
export class ImprimirBajas {
  private readonly api = inject(HospitalizacionApi);
  readonly hojas = signal<HojaBaja[]>([]);
  readonly cargando = signal(true);
  readonly error = signal('');

  constructor() {
    const parametros = inject(ActivatedRoute).snapshot.queryParamMap;
    const central = parametros.get('central') ?? '';
    const dia = parametros.get('dia') ?? undefined;
    const ingreso = parametros.get('ingreso');
    const folio = parametros.get('folio');
    const entrega = parametros.get('entrega');
    const volumen = this.api.bajasVolumen(central, dia, folio ? Number(folio) : undefined);
    const porPaciente = this.api.hojasBaja(central, dia, ingreso ? Number(ingreso) : undefined, parametros.get('cierre') ?? undefined);
    const alta = parametros.get('alta');
    // ?h=...&h=...: varias hojas elegidas en el historial, en una sola impresión.
    const varias = parametros.getAll('h').map((h): Observable<HojaBaja[]> => {
      if (h.startsWith('e:')) return this.api.hojaBajaEntrega(h.slice(2));
      const [c, d, i, cierre] = h.slice(2).split('|');
      return this.api.hojasBaja(c, d, Number(i), cierre || undefined);
    });
    const hojas = varias.length
      ? forkJoin(varias).pipe(map((listas) => listas.flat()))
      : alta
      ? this.api.hojaAlta(Number(alta))
      : entrega
      ? this.api.hojaBajaEntrega(entrega)
      : parametros.get('volumen')
      ? volumen
      : porPaciente;
    // ?ingresos=1,2: solo los pacientes surtidos en el carrito que se acaba de terminar.
    const soloIngresos = (parametros.get('ingresos') ?? '').split(',').filter(Boolean).map(Number);
    hojas.subscribe({
      next: (todas) => {
        const hojas = soloIngresos.length ? todas.filter((h) => h.idIngreso != null && soloIngresos.includes(h.idIngreso)) : todas;
        this.hojas.set(hojas);
        this.cargando.set(false);
        if (hojas.length) setTimeout(() => window.print(), 300);
      },
      error: (error) => {
        this.cargando.set(false);
        this.error.set(mensajeDeError(error, 'No se pudieron preparar las hojas de baja.'));
      },
    });
  }

  imprimir(): void {
    window.print();
  }

  // Quimioterapia y Quirófano usan estas mismas hojas (central = QUIMIO o QUIROFANO); la hoja de un surtido trae el área.
  nombreArea(area: string): string {
    if (area === 'QUIMIO' || area === 'QUIMIOTERAPIA') return 'Quimioterapia';
    if (area === 'QUIROFANO') return 'Quirófano';
    if (area === 'VENTANILLA') return 'Ventanilla';
    if (area === 'ALTA') return 'Devolución de stock a Farmacia';
    if (area === 'HOSPITALIZACION') return 'Hospitalización';
    return `Hospitalización ${area}`;
  }

  // "29 Julio 2026"
  fechaTitulo(valor: string): string {
    const [anio, mes, dia] = valor.slice(0, 10).split('-').map(Number);
    const nombre = new Date(anio, mes - 1, dia).toLocaleDateString('es-MX', { month: 'long' });
    return `${dia} ${nombre.charAt(0).toUpperCase()}${nombre.slice(1)} ${anio}`;
  }

  fecha(valor: string): string {
    const [anio, mes, dia] = valor.slice(0, 10).split('-');
    return `${dia}/${mes}/${anio}`;
  }

  dinero(valor: number | null): string {
    return valor === null ? '' : `$${valor.toFixed(2)}`;
  }
}
