import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AlmacenApi, EntradaRegistrada, FONDOS, mensajeDeError } from '../../almacen-api';
import { formatoCaducidad } from '../../solicitudes-almacen';
import { Session } from '../../../auth/session';
import { Notificaciones } from '../../../shared/notificaciones/notificaciones';
import { Paginacion, Paginador } from '../../../shared/paginador/paginador';
import { descargarExcel } from '../../../shared/reporte-excel';
import { diaLocal } from '../../../shared/fechas';

function haceDias(dias: number): string {
  const d = new Date();
  d.setDate(d.getDate() - dias);
  return diaLocal(d);
}

// Entradas que Almacén registró: el comprobante de cada una se descarga cuando se necesite (no se imprime al
// recibir), se corrige lo confirmado (fondo, carta canje, red fría) y sale el reporte del periodo en PDF o Excel.
@Component({
  selector: 'app-entradas-registradas',
  imports: [FormsModule, Paginador],
  templateUrl: './entradas-registradas.html',
  styleUrls: ['../recepcion-comun.css', '../pedidos/pedidos-recepcion.css', './entradas-registradas.css'],
})
export class EntradasRegistradas {
  private readonly api = inject(AlmacenApi);
  private readonly session = inject(Session);
  private readonly notificaciones = inject(Notificaciones);
  protected readonly fondos = FONDOS;
  protected readonly fecha = formatoCaducidad;

  readonly desde = signal(haceDias(7));
  readonly hasta = signal(diaLocal());
  readonly busqueda = signal('');
  readonly entradas = signal<EntradaRegistrada[]>([]);
  readonly cargando = signal(false);
  readonly error = signal('');

  readonly filtradas = computed(() => {
    const palabras = this.busqueda().toLowerCase().split(/\s+/).filter(Boolean);
    if (!palabras.length) return this.entradas();
    return this.entradas().filter((e) => {
      const texto = [e.medicamento_clave, e.nombre_generico, e.numero_lote, e.proveedor, e.numero_pedido, e.contrato,
        e.orden_suministro, e.fondo, e.carta_canje, e.usuario].filter(Boolean).join(' ').toLowerCase();
      return palabras.every((p) => texto.includes(p));
    });
  });
  readonly pag = new Paginacion(() => this.filtradas());

  // Renglón que se está corrigiendo.
  readonly editando = signal<number | null>(null);
  fondo = '';
  cartaCanje = '';
  redFria = false;

  constructor() {
    this.cargar();
  }

  cargar(): void {
    this.cargando.set(true);
    this.error.set('');
    this.api.entradasRegistradas(this.desde(), this.hasta()).subscribe({
      next: (entradas) => {
        this.cargando.set(false);
        this.entradas.set(entradas);
        this.pag.reiniciar();
      },
      error: (error) => {
        this.cargando.set(false);
        this.error.set(mensajeDeError(error, 'No se pudieron leer las entradas.'));
      },
    });
  }

  fechaHora(valor: string): string {
    return `${formatoCaducidad(valor.slice(0, 10))} ${valor.slice(11, 16)}`;
  }

  editar(e: EntradaRegistrada): void {
    this.editando.set(e.id);
    this.fondo = e.fondo ?? '';
    this.cartaCanje = e.carta_canje ?? '';
    this.redFria = !!e.red_fria;
  }

  guardar(e: EntradaRegistrada): void {
    const cambio = { clave: e.medicamento_clave, fondo: this.fondo || null, cartaCanje: this.cartaCanje || null, redFria: this.redFria };
    this.api.corregirEntrada(e.id, cambio).subscribe({
      next: () => {
        this.entradas.update((lista) => lista.map((x) => (x.id === e.id ? { ...x, fondo: cambio.fondo, carta_canje: cambio.cartaCanje, red_fria: cambio.redFria } : x)));
        this.editando.set(null);
        this.notificaciones.exito('Entrada corregida', `${e.medicamento_clave} lote ${e.numero_lote}.`);
      },
      error: (error) => this.notificaciones.error(mensajeDeError(error, 'No se pudo guardar la corrección.')),
    });
  }

  private quien(): string {
    return this.session.usuarioActual()?.nombreCompleto ?? '';
  }

  async comprobante(e: EntradaRegistrada): Promise<void> {
    const { cargarLogo } = await import('../../despacho/salidas-registradas/comprobante-salidas');
    const { armarComprobanteEntrada } = await import('./comprobante-entradas');
    armarComprobanteEntrada(e, this.quien(), await cargarLogo()).save(`entrada-${e.id}-${e.medicamento_clave}-${e.numero_lote}.pdf`);
  }

  async reporte(formato: 'pdf' | 'excel'): Promise<void> {
    const filas = this.filtradas();
    if (!filas.length) {
      this.notificaciones.error('No hay entradas en el periodo o la búsqueda.', 'Nada que descargar');
      return;
    }
    const { cargarLogo } = await import('../../despacho/salidas-registradas/comprobante-salidas');
    const { armarReporteEntradas } = await import('./comprobante-entradas');
    const ordenadas = [...filas].sort((a, b) => (a.numero_pedido ?? '~').localeCompare(b.numero_pedido ?? '~') || a.fecha_alta.localeCompare(b.fecha_alta));
    const doc = armarReporteEntradas(ordenadas, this.desde(), this.hasta(), this.quien(), await cargarLogo());
    const nombre = `entradas-almacen-${this.desde()}-a-${this.hasta()}`;
    if (formato === 'pdf') doc.save(`${nombre}.pdf`);
    else await descargarExcel(doc, nombre);
  }
}
