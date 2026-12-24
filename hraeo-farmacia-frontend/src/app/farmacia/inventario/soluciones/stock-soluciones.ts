import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ROL_ETIQUETA, Session } from '../../../auth/session';
import { Topbar } from '../../../shared/topbar/topbar';
import { Sidebar } from '../../../shared/sidebar/sidebar';
import { coincide, coincideClave } from '../../../shared/buscar';
import { diaLocal } from '../../../shared/fechas';
import { mensajeDeError } from '../../../almacen/almacen-api';
import { FARMACIA_MENU } from '../../farmacia-nav';
import { Baja, FarmaciaApi, LoteFarmacia } from '../../farmacia-api';
import { abrirHojaStock, pestanaParaImprimir } from '../../hojas-baja/abrir-hoja-baja';
import { agruparSoluciones, bajasJuntas, esSolucion, repartir, Solucion } from './soluciones';

// Farmacia · Stock de soluciones: las soluciones se le dan al área en cantidades grandes y no por paciente, así que se
// dan de baja aquí (motivo "Baja por stock (área)"). Se escriben las piezas y salen del lote que caduca primero.
@Component({
  selector: 'app-stock-soluciones',
  imports: [FormsModule, Topbar, Sidebar],
  templateUrl: './stock-soluciones.html',
  styleUrls: ['../../panel-farmacia/panel-farmacia.css', '../../farmacia-comun.css', './stock-soluciones.css'],
})
export class StockSoluciones {
  protected readonly session = inject(Session);
  protected readonly rolEtiqueta = ROL_ETIQUETA;
  private readonly api = inject(FarmaciaApi);
  readonly items = FARMACIA_MENU;
  readonly hoy = diaLocal();
  readonly inicioAnio = `${this.hoy.slice(0, 4)}-01-01`;

  readonly lotes = signal<LoteFarmacia[]>([]);
  readonly cargando = signal(true);
  readonly error = signal('');
  readonly busqueda = signal('');
  readonly paso = signal<'CAPTURA' | 'CONFIRMAR' | 'LISTO'>('CAPTURA');
  // Piezas escritas por clave.
  readonly pedidas = signal<Record<string, number | null>>({});
  readonly otraArea = signal(false);
  readonly areaEscrita = signal('');
  readonly fechaBaja = signal(this.hoy);
  readonly guardando = signal(false);
  readonly hechas = signal<Baja[]>([]);
  // Todas las bajas por stock de soluciones; en la tabla salen las últimas 20.
  readonly historial = signal<Baja[]>([]);
  readonly ultimas = computed(() => this.historial().slice(0, 20));

  readonly soluciones = computed(() => agruparSoluciones(this.lotes(), this.hoy));
  readonly visibles = computed(() => {
    const texto = this.busqueda().trim();
    return texto ? this.soluciones().filter((s) => coincideClave(s.clave, texto) || coincide(`${s.clave} ${s.medicamento}`, texto)) : this.soluciones();
  });
  readonly elegidas = computed(() => this.soluciones().filter((s) => this.escribio(s.clave)));
  readonly area = computed(() => (this.otraArea() ? this.areaEscrita().trim() : 'Quimioterapia'));
  readonly partidas = computed(() => this.elegidas().flatMap((s) => repartir(s, Number(this.pedidas()[s.clave]))));
  readonly totalPiezas = computed(() => this.partidas().reduce((t, p) => t + p.piezas, 0));
  readonly falta = computed(() => {
    if (!this.elegidas().length) return 'Escribe las piezas de al menos una solución.';
    const mal = this.elegidas().find((s) => this.piezasMal(s));
    if (mal) return `Revisa las piezas de ${mal.clave}: de 1 a ${this.numero(mal.piezas)}.`;
    if (!this.area()) return 'Escribe a qué área se le da.';
    return '';
  });

  constructor() {
    this.cargar();
  }

  private cargar(): void {
    this.api.existencias().subscribe({
      next: (lotes) => {
        this.lotes.set(lotes);
        this.cargando.set(false);
      },
      error: (e) => {
        this.error.set(mensajeDeError(e, 'No se pudieron cargar las soluciones.'));
        this.cargando.set(false);
      },
    });
    this.api.bajas().subscribe({
      next: (bajas) => this.historial.set(bajas.filter((b) => b.motivo === 'STOCK_AREA' && esSolucion(b.clave))),
      error: () => this.historial.set([]),
    });
  }

  private escribio(clave: string): boolean {
    const p = this.pedidas()[clave];
    return p != null && String(p) !== '';
  }

  piezasMal(s: Solucion): boolean {
    const p = Number(this.pedidas()[s.clave]);
    return this.escribio(s.clave) && (!Number.isInteger(p) || p <= 0 || p > s.piezas);
  }

  ponerPiezas(clave: string, piezas: number | null): void {
    this.pedidas.update((p) => ({ ...p, [clave]: piezas }));
  }

  /** De qué lotes van a salir las piezas escritas. */
  saldraDe(s: Solucion): { lote: LoteFarmacia; piezas: number }[] {
    return this.escribio(s.clave) && !this.piezasMal(s) ? repartir(s, Number(this.pedidas()[s.clave])) : [];
  }

  revisar(): void {
    if (this.falta()) return;
    this.error.set('');
    this.paso.set('CONFIRMAR');
    window.scrollTo({ top: 0, behavior: 'smooth' });
  }

  confirmar(): void {
    if (this.falta() || this.guardando()) return;
    this.guardando.set(true);
    this.error.set('');
    // La pestaña de la hoja se abre en el clic: si se abre después, el navegador la bloquea.
    const pestana = pestanaParaImprimir();
    const partidas = this.partidas().map((p) => ({ loteId: p.lote.id, piezas: p.piezas }));
    this.api.registrarBajas(partidas, 'STOCK_AREA', this.area(), this.fechaBaja()).subscribe({
      next: (bajas) => {
        this.guardando.set(false);
        this.hechas.set(bajas);
        this.pedidas.set({});
        this.paso.set('LISTO');
        abrirHojaStock(bajas, pestana);
        this.cargar();
      },
      error: (e) => {
        pestana?.close();
        this.guardando.set(false);
        this.error.set(mensajeDeError(e, 'No se dio de baja nada.'));
        // Pudo cambiar la existencia mientras se capturaba: se vuelve a leer para revisar otra vez.
        this.paso.set('CAPTURA');
        this.cargar();
      },
    });
  }

  otraBaja(): void {
    this.hechas.set([]);
    this.paso.set('CAPTURA');
  }

  /** Otra vez la hoja de la baja que se acaba de hacer. */
  imprimir(): void {
    abrirHojaStock(this.hechas());
  }

  /** La hoja de una baja anterior, con todo lo que se confirmó junto. */
  reimprimir(baja: Baja): void {
    abrirHojaStock(bajasJuntas(baja, this.historial()));
  }

  piezasDe(bajas: Baja[]): number {
    return bajas.reduce((t, b) => t + b.piezas, 0);
  }

  fecha(iso: string): string {
    return iso.slice(0, 10).split('-').reverse().join('/');
  }

  numero(valor: number): string {
    return valor.toLocaleString('es-MX');
  }
}
