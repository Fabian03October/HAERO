import { Component, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { AlmacenApi } from '../../almacen/almacen-api';
import { ROL_ETIQUETA, Session } from '../../auth/session';
import { Topbar } from '../../shared/topbar/topbar';
import { Sidebar } from '../../shared/sidebar/sidebar';
import { MESES_STOCK_MAXIMO, MESES_STOCK_MINIMO, RotacionAlmacen, TIPO_ALERTA_TEXTO } from '../../almacen/rotacion-almacen';
import { menuSupervision } from '../supervision-nav';

import { AREAS_ENTREGA, AuditoriaApi, mesActual } from '../reportes/auditoria-api';
import { Alerta, CADUCADO_SIN_TERMINAR, nombreTipo } from '../reportes/auditoria-comun';
import { GraficaBarras, sumarPor } from '../reportes/grafica-barras';
import { ConteoRecetas, SERIES_RECETAS } from '../reportes/recetas-reporte';
import { Fila } from '../reportes/tabla-reporte';

// Alertas que se muestran en el Inicio; el resto en la página de alertas.
const ALERTAS_EN_INICIO = 6;

// Supervisión · Inicio del jefe general: lo que hay que atender (alertas de auditoría) y el abasto de
// Almacén (HU17: qué claves están en riesgo y desde cuándo, CA5). Solo lectura.
@Component({
  selector: 'app-panel-supervision',
  imports: [RouterLink, Topbar, Sidebar, GraficaBarras],
  templateUrl: './panel-supervision.html',
  styleUrls: ['../../almacen/panel-almacen/panel-almacen.css', './panel-supervision.css'],
})
export class PanelSupervision {
  protected readonly session = inject(Session);
  protected readonly rotacion = inject(RotacionAlmacen);
  protected readonly rolEtiqueta = ROL_ETIQUETA;
  protected readonly mesesMinimo = MESES_STOCK_MINIMO;
  protected readonly mesesMaximo = MESES_STOCK_MAXIMO;
  protected readonly tipoTexto = TIPO_ALERTA_TEXTO;
  readonly items = menuSupervision(this.session.usuarioActual()?.puesto);

  readonly fechaHoy = (() => {
    const fecha = new Date().toLocaleDateString('es-MX', { weekday: 'long', day: 'numeric', month: 'long', year: 'numeric' });
    return fecha.charAt(0).toUpperCase() + fecha.slice(1);
  })();

  readonly primerNombre = computed(() => (this.session.usuarioActual()?.nombreCompleto ?? '').split(' ')[0]);

  private readonly porEstado = computed(() => {
    const cuenta = { DESABASTO: 0, SOBREABASTO: 0, NORMAL: 0, SIN_CONSUMO: 0 };
    for (const item of this.rotacion.rotacion()) cuenta[item.estado]++;
    return cuenta;
  });

  readonly indicadores = computed(() => {
    const cuenta = this.porEstado();
    return [
      { titulo: 'Riesgo de desabasto', valor: cuenta.DESABASTO, detalle: `En su mínimo o por debajo (${MESES_STOCK_MINIMO} meses de CPM)`, ruta: '/supervision/alertas', tono: 'danger' },
      { titulo: 'Riesgo de sobreabasto', valor: cuenta.SOBREABASTO, detalle: `En su máximo o por encima (${MESES_STOCK_MAXIMO} meses de CPM)`, ruta: '/supervision/alertas', tono: 'warning' },
      { titulo: 'Claves en rango', valor: cuenta.NORMAL, detalle: 'Entre su mínimo y su máximo', ruta: '/supervision/cpm', tono: 'success' },
      { titulo: 'Sin consumo', valor: cuenta.SIN_CONSUMO, detalle: 'Sin salidas a Farmacia registradas en SICOMED', ruta: '/supervision/cpm', tono: 'info' },
    ];
  });

  // Las más antiguas primero: son las que llevan más tiempo en riesgo.
  readonly alertas = computed(() => this.rotacion.alertasActivas().slice(0, ALERTAS_EN_INICIO));
  readonly alertasRestantes = computed(() => this.rotacion.alertasActivas().length - this.alertas().length);

  // Avisos de Intelisis "por revisar" sin atender (cancelaciones y cambios en lotes); Supervisión solo los consulta.
  readonly avisosPorRevisar = signal(0);

  // Lo que hay que atender, de las mismas alertas de Auditoría (null = todavía no se sabe).
  private readonly auditoria = signal<Alerta[] | null>(null);
  readonly errorAuditoria = signal(false);
  /** Contabilidad todavía no tiene pantallas (las hacen otros compañeros). */
  readonly sinPantallas = this.session.usuarioActual()?.puesto === 'AUXILIAR_CONTABILIDAD';
  readonly porAtender = computed(() => {
    const lista = this.auditoria();
    if (!lista) return [];
    const sinRevisar = lista.filter((a) => !a.revision);
    const caducados = sinRevisar.filter((a) => CADUCADO_SIN_TERMINAR.includes(a.tipo)).length;
    const graves = sinRevisar.filter((a) => a.gravedad === 'ALTA').length;
    const desabasto = lista.filter((a) => a.tipo === 'DESABASTO').length;
    const tono = (n: number, malo: string) => (n ? malo : 'success');
    return [
      { titulo: 'Caducado sin terminar', valor: caducados, detalle: 'Falta el acta, recibirla o subirla firmada', ruta: '/supervision/auditoria/alertas', tono: tono(caducados, 'danger') },
      { titulo: 'Alertas graves', valor: graves, detalle: 'De Auditoría, sin revisar', ruta: '/supervision/auditoria/alertas', tono: tono(graves, 'danger') },
      { titulo: 'Desabasto en Farmacia', valor: desabasto, detalle: 'Claves que faltaron a pacientes y siguen en cero', ruta: '/supervision/auditoria/abasto', tono: tono(desabasto, 'warning') },
      { titulo: 'Lotes por caducar', valor: lista.filter((a) => a.tipo === 'POR_CADUCAR').length, detalle: 'En 3 meses o menos', ruta: '/supervision/auditoria/alertas', tono: 'info' },
    ];
  });

  readonly graficaAlertas = computed(() => sumarPor((this.auditoria() ?? []).filter((a) => !a.revision && a.gravedad !== 'AVISO'), nombreTipo));
  readonly recetas = signal<Fila[]>([]);
  readonly seriesRecetas = SERIES_RECETAS;

  constructor() {
    if (this.sinPantallas) return;
    inject(AuditoriaApi).get<Alerta[]>('alertas').subscribe({ next: (l) => this.auditoria.set(l), error: () => this.errorAuditoria.set(true) });
    inject(AuditoriaApi).get<ConteoRecetas[]>('recetas', mesActual()).subscribe({
      next: (l) => this.recetas.set(l.map((c) => ({ ...c, area: AREAS_ENTREGA[c.area] ?? c.area }))), error: () => {},
    });
    // Lo vigente en el servidor al entrar, aunque nadie de Almacén esté conectado (HU17 CA4).
    this.rotacion.recargar();
    inject(AlmacenApi).resumenAvisosIntelisis().subscribe({
      next: (resumen) => this.avisosPorRevisar.set(resumen.REVISAR ?? 0),
      error: () => {},
    });
  }

  medicamento(clave: string): string {
    return this.rotacion.buscar(clave)?.medicamento ?? '';
  }

  diasDesde(fecha: string): string {
    const dias = Math.floor((Date.now() - new Date(fecha).getTime()) / 86400000);
    if (dias <= 0) return 'desde hoy';
    return dias === 1 ? 'desde hace 1 día' : `desde hace ${dias} días`;
  }
}
