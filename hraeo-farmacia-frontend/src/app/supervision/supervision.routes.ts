import { CartaCanje } from './reportes/carta-canje';
import { Routes } from '@angular/router';
import { PanelSupervision } from './panel-supervision/panel-supervision';
import { AlertasSupervision } from './alertas/alertas-supervision';
import { CpmSupervision } from './cpm/cpm-supervision';
import { SeccionSupervision } from './seccion-supervision';
import { Existencias } from '../almacen/existencias/existencias';
import { SalidasRegistradas } from '../almacen/despacho/salidas-registradas/salidas-registradas';
import { MovimientosExternos } from '../almacen/movimientos-especiales/externos/movimientos-externos';
import { ReporteMermas } from './reportes/mermas/reporte-mermas';
import { ReporteCanjes } from './reportes/canjes/reporte-canjes';
import { ReporteExternos } from './reportes/externos/reporte-externos';
import { ComparacionIntelisis } from '../almacen/recepcion-almacen/intelisis/comparacion-intelisis';
import { roleGuard } from '../auth/role-guard';
import { DocumentosFirmados } from './documentos/documentos-firmados';
import { ExistenciasFarmacia } from '../farmacia/inventario/existencias/existencias-farmacia';
import { HojasBaja } from '../farmacia/hojas-baja/hojas-baja';
import { Trazabilidad } from '../farmacia/trazabilidad/trazabilidad';
import { Responsables } from '../farmacia/responsables/responsables';
import { ConsumoFuenteReporte } from './reportes/consumo-fuente';
import { EntradasSalidasReporte } from './reportes/entradas-salidas';
import { RecetasReporte } from './reportes/recetas-reporte';
import { AnalisisSituacional } from './reportes/analisis-situacional';
import { CaducadosReporte } from './reportes/caducados-reporte';
import { Bitacora } from './reportes/bitacora';
import { AlertasAuditoria } from './reportes/alertas-auditoria';
import { ErroresQuimicos } from './reportes/errores-quimicos';
import { FichaQuimico } from './reportes/ficha-quimico';
import { InventarioAuditoria } from './reportes/inventario-auditoria';
import { ResponsablesAuditoria } from './reportes/responsables-auditoria';
import { ConteosQuimicos } from './reportes/conteos-quimicos';
import { DatosCompra } from './reportes/datos-compra';
import { ReportesInstituto } from './reportes/reportes-instituto';
import { InventarioGenerico } from './reportes/inventario-generico';
import { RecetasClaveReporte } from './reportes/recetas-clave';

export const SUPERVISION_ROUTES: Routes = [
  { path: '', component: PanelSupervision, canActivate: [roleGuard], data: { roles: ['SUPERVISION'] } },
  { path: 'alertas', component: AlertasSupervision, canActivate: [roleGuard], data: { roles: ['SUPERVISION'] } },
  { path: 'cpm', component: CpmSupervision, canActivate: [roleGuard], data: { roles: ['SUPERVISION'] } },
  // Consultas de solo lectura: las mismas pantallas que usa Almacén, sin sus acciones.
  {
    path: 'consultas',
    component: SeccionSupervision,
    canActivate: [roleGuard],
    data: { roles: ['SUPERVISION'] },
    children: [
      { path: '', pathMatch: 'full', redirectTo: 'existencias' },
      { path: 'existencias', component: Existencias },
      { path: 'salidas', component: SalidasRegistradas },
      { path: 'prestamos', component: MovimientosExternos, data: { soloLectura: true } },
      // SICOMED contra Intelisis: avisos y diferencias en cajas (solo consulta).
      { path: 'intelisis', component: ComparacionIntelisis },
    ],
  },
  // HU57: pantallas de Farmacia de solo consulta (traen su propio menú, el de Supervisión).
  { path: 'farmacia', pathMatch: 'full', redirectTo: 'farmacia/existencias' },
  { path: 'farmacia/existencias', component: ExistenciasFarmacia, canActivate: [roleGuard], data: { roles: ['SUPERVISION'] } },
  { path: 'farmacia/hojas-baja', component: HojasBaja, canActivate: [roleGuard], data: { roles: ['SUPERVISION'] } },
  { path: 'farmacia/trazabilidad', component: Trazabilidad, canActivate: [roleGuard], data: { roles: ['SUPERVISION'] } },
  { path: 'farmacia/responsables', component: Responsables, canActivate: [roleGuard], data: { roles: ['SUPERVISION'] } },
  // Reportes que el documento de la Iteración 2 deja anunciados (HU18, HU19, HU20).
  {
    path: 'reportes',
    component: SeccionSupervision,
    canActivate: [roleGuard],
    data: { roles: ['SUPERVISION'] },
    children: [
      { path: '', pathMatch: 'full', redirectTo: 'documentos' },
      { path: 'mermas', component: ReporteMermas },
      { path: 'canjes', component: ReporteCanjes },
      { path: 'instituciones', component: ReporteExternos },
      { path: 'documentos', component: DocumentosFirmados },
    ],
  },
  // HU62–HU69: reportes de auditoría.
  { path: 'auditoria/trazabilidad', component: Trazabilidad, canActivate: [roleGuard], data: { roles: ['SUPERVISION'] } },
  {
    path: 'auditoria',
    component: SeccionSupervision,
    canActivate: [roleGuard],
    data: { roles: ['SUPERVISION'] },
    children: [
      { path: '', pathMatch: 'full', redirectTo: 'alertas' },
      { path: 'consumo-fuente', component: ConsumoFuenteReporte },
      { path: 'entradas-salidas', component: EntradasSalidasReporte },
      { path: 'recetas', component: RecetasReporte },
      { path: 'abasto', component: AnalisisSituacional },
      { path: 'caducados', component: CaducadosReporte },
      { path: 'bitacora', component: Bitacora },
      { path: 'alertas', component: AlertasAuditoria },
      { path: 'errores', component: ErroresQuimicos },
      { path: 'ficha', component: FichaQuimico },
      { path: 'responsables', component: ResponsablesAuditoria },
      { path: 'conteos', component: ConteosQuimicos },
      { path: 'inventario', component: InventarioAuditoria },
    ],
  },
  // HU67–HU71: Transparencia y carta canje.
  {
    path: 'transparencia',
    component: SeccionSupervision,
    canActivate: [roleGuard],
    data: { roles: ['SUPERVISION'] },
    children: [
      { path: '', pathMatch: 'full', redirectTo: 'datos-compra' },
      { path: 'datos-compra', component: DatosCompra },
      { path: 'instituto', component: ReportesInstituto },
      { path: 'inventario', component: InventarioGenerico },
      { path: 'recetas', component: RecetasClaveReporte },
      { path: 'carta-canje', component: CartaCanje },
    ],
  },
];
