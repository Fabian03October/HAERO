import type { ActaCaducos, PendienteActa } from '../shared/actas-caducos/actas-caducos';
import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, catchError, forkJoin, map, of } from 'rxjs';
import { API_BASE_URL } from '../api-config';
import { Session } from '../auth/session';

// Tipos copiados de los DTOs del backend (com.example.backend.farmacia.dto).
// Los nombres de campo deben coincidir letra por letra con los del backend.
// Farmacia cuenta en piezas; las cajas son de referencia.

export type EstadoLoteFarmacia = 'FEFO' | 'ESPERA' | 'VENCIDO';

// HU27: lote del inventario de Farmacia.
export interface LoteFarmacia {
  id: number;
  clave: string;
  medicamento: string;
  piezasPorCaja: number | null;
  lote: string;
  caducidad: string;
  piezas: number;
  cajas: number | null;
  estado: EstadoLoteFarmacia;
  porCaducar: boolean;
  loteAlmacenId: number | null;
  // Códigos de barras de la caja ligados a la clave (del alta inicial); son los que se escanean al surtir.
  codigos: string[];
  // Estante donde está en Farmacia.
  ubicacion: string | null;
  // Ya caducó, pero estaba vigente el día del surtido que se captura tarde.
  caducoDespues?: boolean;
}

// HU25: conteo del inventario inicial (V41). Primero se registran los códigos y lotes de cada
// estante, luego se capturan las piezas y al final se guarda todo junto, una sola vez.
// Área del conteo inicial: Almacén cuenta cajas y Farmacia piezas.
export type AreaConteo = 'almacen' | 'farmacia';

export interface RenglonConteo {
  id: number;
  codigo: string;
  clave: string;
  medicamento: string;
  piezasPorCaja: number | null;
  lote: string;
  caducidad: string;
  // Estante; null si se registró sin estante.
  ubicacion: string | null;
  // Piezas. null = todavía no se cuenta; 0 = no había.
  cantidad: number | null;
  registradoPor: string;
  registradoEn: string;
  contadoPor: string | null;
  contadoEn: string | null;
  // Ya pasó a Existencias (guardado por partes): no se edita.
  guardadoEn: string | null;
}

export interface EstadoConteo {
  area: string;
  // true cuando ya se guardó: ya no se puede contar ni dar de alta inicial.
  cerrado: boolean;
  cerradoEn: string | null;
  cerradoPor: string | null;
  totalRenglones: number;
  sinCantidad: number;
  renglones: RenglonConteo[];
  // Corregir, mover, quitar y guardar: solo los responsables (farmacia.conteo.editores).
  puedeEditar: boolean;
}

// Caja escaneada. La clave solo se manda cuando el backend dijo que el código es nuevo (404).
// Lote que Intelisis tiene en existencia de una clave, para elegirlo. Farmacia ya se dio de baja
// completa en Intelisis, así que es lo que debe haber en Almacén.
export interface LoteIntelisisConteo {
  lote: string;
  // null: Intelisis no tiene su caducidad; se escribe a mano.
  caducidad: string | null;
  // null: no está en Intelisis, ya se registró a mano en el conteo.
  piezas: number | null;
  // Piezas entre piezas por caja; null si la clave no tiene piezas por caja o no está en Intelisis.
  cajas?: number | null;
}

export interface NuevoRenglonConteo {
  codigo: string;
  clave?: string;
  lote: string;
  caducidad: string;
  ubicacion?: string;
}

// HU26
export interface PartidaPorRecibir {
  movimientoId: number;
  lote: string;
  caducidad: string;
  cajas: number;
  fechaDespacho: string;
  despachadoPor: string;
}

export interface DespachoPorRecibir {
  solicitudId: number;
  fechaSolicitud: string;
  clave: string;
  medicamento: string;
  piezasPorCaja: number | null;
  cajasPedidas: number;
  cajasDespachadas: number;
  partidas: PartidaPorRecibir[];
  // Lo que Farmacia ya tiene de esa clave y en qué estante (null: es nueva en Farmacia).
  piezasEnFarmacia: number | null;
  ubicacionSugerida: string | null;
}

export interface Recepcion {
  id: number;
  solicitudId: number;
  fecha: string;
  usuario: string;
  clave: string;
  medicamento: string;
  cajasDespachadas: number;
  cajasRecibidas: number;
  piezasRecibidas: number;
  diferencia: number;
  motivo: string | null;
}

// HU28
export interface Paciente {
  nombre: string;
  expediente: string | null;
  curp: string | null;
}

// Lo que un paciente ya recibió (EntregasRecientesController.EntregaReciente).
export interface EntregaReciente {
  clave: string;
  medicamento: string;
  fecha: string;
  piezas: number;
  folioEntrega: string;
  folioReceta: string;
  despachador: string;
}

// Receta firmada en Intelisis (solo folio, fecha, origen, clave y cantidad).
export interface PartidaRecetaIntelisis {
  clave: string | null;
  medicamento: string;
  piezasPorCaja: number | null;
  cantidad: number;
  enCatalogo: boolean;
  // La clave que escribió el médico; distinta de "clave" si Farmacia la cambió ("Cambiar clave").
  claveIndicada: string | null;
  // Indicación del médico y piezas que alcanzan para 2 meses según ella; null si no se entiende.
  indicacion: string | null;
  piezasDosMeses: number | null;
}

export interface RecetaIntelisis {
  folio: string | null;
  // ID_Receta de Intelisis; la búsqueda por folio acepta este número o el folio.
  idReceta: string;
  fecha: string | null;
  origen: string | null;
  paciente: Paciente;
  // Estado de esa receta en SICOMED; null si todavía no se registra.
  estadoEnHaero: EstadoReceta | null;
  partidas: PartidaRecetaIntelisis[];
  // Médico que hizo la receta y, si es otro, su médico adscrito.
  medico: string | null;
  medicoAdscrito: string | null;
  // Estatus en Intelisis: por folio sale aunque no esté firmada (FIRMADO, SINFIRMAR…).
  estatus: string | null;
}

export interface EntregaRequest {
  folioReceta: string;
  paciente?: Paciente;
  claves: { clave: string; piezasIndicadas?: number; noDispensada: boolean; motivo?: string }[];
  // Sin lote (el código no es GS1) el backend toma el lote que sale primero (HU30).
  cajas: { clave: string; lote?: string; piezas: number; codigo?: string }[];
  // Si al paciente ya se le entregó alguna de estas claves en los últimos 7 días.
  justificacionRepetida?: string;
  // Ventanilla: por qué se entrega más de lo que alcanza para 2 meses ("clave: motivo; …").
  justificacionDosMeses?: string;
  correccionIndicada?: string;
  // Día real del surtido (AAAA-MM-DD); vacío = hoy.
  fecha?: string;
  // Receta cancelada en Devoluciones por error: se reabre y se surte.
  reabrirCancelada?: boolean;
  // Claves de la receta de Intelisis que se quitaron a propósito, con el motivo: ya no se vuelven a proponer.
  quitadas?: { clave: string; motivo: string }[];
}

/** Clave de la receta de Intelisis que no quedó guardada en SICOMED (se quitó antes sin motivo). */
export interface ClaveNoGuardada {
  clave: string;
  medicamento: string;
  piezasPorCaja: number | null;
  piezasIndicadas: number;
}

/** Lo que ya se le entregó al paciente de una clave en los últimos días (7; Ventanilla, seis meses), en cualquier área. */
export interface EntregaPrevia {
  fecha: string;
  folioEntrega: string;
  receta: string;
  area: string;
  clave: string;
  medicamento: string;
  piezas: number;
}

export type EstadoReceta = 'SURTIDA' | 'PARCIAL' | 'NO_DISPENSADA';

export interface ClaveReceta {
  clave: string;
  medicamento: string;
  piezasPorCaja: number | null;
  indicada: number;
  entregada: number;
  pendiente: number;
  noDispensada: boolean;
  motivo: string | null;
  // Cada vez que no se le entregó la clave (o se le entregó a medias): no se borra.
  historialFaltantes: Faltante[];
}

export interface Faltante {
  fecha: string;
  // ANTES_HAERO: al cerrar una receta de antes de HAERO, lo que faltaba ya se había entregado (no es faltante).
  tipo: 'NO_DISPENSADA' | 'PARCIAL' | 'ANTES_HAERO';
  piezas: number;
  motivo: string;
  usuario: string;
}

export interface Receta {
  folio: string;
  expediente: string | null;
  paciente: string;
  curp: string | null;
  fecha: string;
  despachador: string;
  estado: EstadoReceta;
  claves: ClaveReceta[];
  // A medias y con más de 30 días (vigencia): ya no se surte lo que faltó.
  vencida: boolean;
  // Veces que se resurtió con el mismo folio y fecha de la última entrega.
  resurtimientos: number;
  ultimaEntrega: string | null;
  // Como viene en Intelisis; vacío si la receta se capturó a mano.
  medico: string | null;
  medicoAdscrito: string | null;
  idRecetaIntelisis: string | null;
  // Cada entrega de la receta por clave y lote, de la más antigua a la más reciente.
  entregas: EntregaDeReceta[];
  // A medias y su receta de Intelisis es de antes del 30/11/2026: se puede cerrar (lo que falta se dio antes, según la hoja).
  antesDeHaero?: boolean;
}

// Entrega parcial que no es faltante: el médico indicó surtir por bloques (ej. 2 cajas cada 2 meses). Como en el
// backend (ServicioEntregas.POR_PERIODOS): no pide existencia, no es "clave pendiente" y lo que falta se entrega en
// los siguientes periodos (la receta vale hasta 1 año, no 30 días).
export const POR_PERIODOS = 'Por periodos (indicación médica)';

export function esPorPeriodos(motivo: string | null | undefined): boolean {
  return !!motivo && motivo.normalize('NFD').replace(/\p{M}/gu, '').toLowerCase().replace(/\s+/g, ' ').trim().startsWith('por periodo');
}

/** Lo que anotó el despachador después de "Por periodos" (ej. "TX 2 meses"); vacío si no anotó nada. */
export function detallePeriodos(motivo: string | null | undefined): string {
  if (!esPorPeriodos(motivo)) return '';
  const texto = motivo!.trim();
  return (texto.startsWith(POR_PERIODOS) ? texto.slice(POR_PERIODOS.length) : texto.replace(/^por per[ií]odos?/i, '')).replace(/^[\s·:,-]+/, '').trim();
}

/** El motivo que se guarda: "Por periodos (indicación médica) · TX 2 meses". */
export function motivoPeriodos(detalle: string): string {
  const d = detalle.trim();
  return d ? `${POR_PERIODOS} · ${d}` : POR_PERIODOS;
}

/** Lo pendiente de la receta se dejó para el siguiente periodo (último motivo de alguna clave pendiente). */
export function recetaPorPeriodos(receta: Receta): boolean {
  return receta.claves.some((c) => c.pendiente > 0 && !c.noDispensada && esPorPeriodos(c.historialFaltantes?.at(-1)?.motivo));
}

export interface EntregaDeReceta {
  fecha: string;
  folio: string;
  clave: string;
  lote: string;
  piezas: number;
  devueltas: number;
  usuario: string;
}

export interface PartidaEntregada {
  partidaId: number;
  clave: string;
  medicamento: string;
  lote: string;
  caducidad: string;
  entregada: number;
  devuelta: number;
}

// Alta por devolución de stock: con partidaEntregaId se liga a lo entregado al paciente; sin él, clave + lote.
export interface PartidaAlta {
  partidaEntregaId?: number | null;
  loteId?: number | null;
  clave?: string | null;
  lote?: string | null;
  piezas: number;
}
export interface NuevaAlta {
  motivo: string;
  paciente?: string | null;
  expediente?: string | null;
  partidas: PartidaAlta[];
}
export interface AltaResumen {
  folio: number;
  fecha: string;
  motivo: string;
  paciente: string | null;
  expediente: string | null;
  registro: string;
  piezas: number;
}

// Un surtido de cualquier área (Ventanilla, Hospitalización, Quimioterapia, Quirófano) para reimprimir su hoja de baja.
export interface SurtidoHistorial {
  id: number;
  folio: string;
  fecha: string;
  area: 'VENTANILLA' | 'HOSPITALIZACION' | 'QUIMIOTERAPIA' | 'QUIROFANO';
  receta: string;
  paciente: string | null;
  expediente: string | null;
  piezas: number;
  despachador: string;
  // Hospitalización con carrito terminado: su hoja por paciente (central, día, ingreso).
  central: string | null;
  diaHoja: string | null;
  ingreso: number | null;
  // Todas las entregas de esa receta en el día (el carrito guarda una por medicamento).
  entregas: number[];
  // Hospitalización: el despacho (cierre de carrito) al que pertenecen; su hoja trae solo eso.
  cierre: string | null;
}

export interface EntregaRegistrada {
  id: number | null;
  folio: string | null;
  fecha: string;
  partidas: PartidaEntregada[];
  receta: Receta;
}

export interface ClavePendiente {
  clave: string;
  medicamento: string;
  piezas: number;
  recetas: number;
}

// HU34
export interface EntregaEncontrada {
  id: number;
  folio: string;
  receta: string;
  expediente: string | null;
  paciente: string;
  fecha: string;
  despachador: string;
  partidas: PartidaEntregada[];
}

export interface Devolucion {
  id: number;
  folioEntrega: string;
  clave: string;
  lote: string;
  piezas: number;
  danado: boolean;
  fecha: string;
  enResumen: 'RESTA' | 'DEVOLUCION';
  diaResumen: string;
  // Paciente de la entrega que se devolvió.
  paciente: string;
  expediente: string | null;
  // Detalle: a qué devolución pertenece, por qué, quién la registró y de qué entrega venía.
  devolucionId?: number;
  motivo?: string | null;
  registro?: string | null;
  receta?: string | null;
  medicamento?: string | null;
  caducidad?: string | null;
  verificacion?: 'ESCANEO' | 'MANUAL' | 'CARRITO' | null;
  fechaEntrega?: string | null;
  entrego?: string | null;
  estadoReceta?: string | null;
}

// HU35
export type MotivoBaja = 'CADUCIDAD' | 'DANO' | 'EXTRAVIO' | 'STOCK_AREA';
// Los que se eligen a mano en Existencias (lo caducado se da de baja solo). En STOCK_AREA el detalle es el área.
export type MotivoBajaManual = Exclude<MotivoBaja, 'CADUCIDAD'>;
export const MOTIVO_BAJA_TEXTO: Record<MotivoBaja, string> = {
  CADUCIDAD: 'Caducidad', DANO: 'Daño', EXTRAVIO: 'Extravío', STOCK_AREA: 'Baja por stock (área)',
};

// Mínimo de Farmacia: consumo diario (SICOMED últimos 30 días, o Intelisis 6 meses) × días de cobertura.
export interface StockMinimoFarmacia {
  diasCobertura: number;
  origenConsumo: 'SICOMED' | 'INTELISIS';
  claves: { clave: string; medicamento: string; existencia: number; consumoDiario: number; minimo: number; diasQueAlcanza: number;
    origenConsumo: string; pedidoAbierto: boolean }[];
}

export interface Baja {
  id: number;
  clave: string;
  medicamento: string;
  lote: string;
  caducidad: string;
  piezas: number;
  motivo: MotivoBaja;
  detalle: string | null;
  fecha: string;
  usuario: string;
  deDevolucion: boolean;
  // Estante donde estaba (para retirarlo y entregarlo).
  ubicacion?: string | null;
  // Cuándo se capturó en SICOMED (si la baja se registró después del día en que pasó).
  registradoEn?: string | null;
}

// HU31 y HU32
export type EstadoDia = 'PENDIENTE' | 'DADO_DE_BAJA' | 'VERIFICADO';

export interface RenglonResumen {
  claveIntelisis: string;
  clave: string;
  medicamento: string;
  lote: string;
  piezas: number;
  piezasPorCaja: number | null;
  pacientes: number;
}

export interface RenglonBaja {
  claveIntelisis: string;
  lote: string;
  piezas: number;
  motivo: string;
}

export interface ResumenArea {
  area: string;
  nombre: string;
  piezas: number;
  claves: number;
  pacientes: number;
  entregasSinBaja: number;
  foliosBaja: string;
}

export interface CorteDia {
  dia: string;
  // Último día del periodo (igual a dia si es un solo día).
  hasta: string;
  estado: EstadoDia;
  folioIntelisis: string | null;
  marcadoEn: string | null;
  marcadoPor: string | null;
  cambiosDespuesDeLaBaja: number;
  consumo: RenglonResumen[];
  devoluciones: RenglonResumen[];
  bajas: RenglonBaja[];
  totalClaves: number;
  totalPiezas: number;
  totalPacientes: number;
  diasPendientes: string[];
  // Hospitalización, Quimioterapia y Quirófano: se capturan con la baja de su área, no con esta.
  areas: ResumenArea[];
}

export type ResultadoVerificacion = 'CUADRA' | 'FALTA' | 'DE_MAS';

export interface RenglonVerificacion {
  claveIntelisis: string;
  lote: string;
  haero: number;
  intelisis: number;
  diferencia: number;
  resultado: ResultadoVerificacion;
}

export interface Verificacion {
  dia: string;
  estado: EstadoDia;
  sincronizadoEn: string | null;
  renglones: RenglonVerificacion[];
}

// HU33
export interface PasoRecorrido {
  etapa: string;
  fecha: string | null;
  detalle: string;
  // De dónde salió el dato; null si no hay registro.
  fuente: 'HAERO' | 'Intelisis' | null;
}

// Lote de un medicamento con lo que saben SICOMED e Intelisis (existencias en sus unidades).
export interface LoteTrazable {
  clave: string;
  medicamento: string | null;
  lote: string;
  // Sufijos de Intelisis (origen del recurso: SCC, UNOPS, FONSABI...).
  sufijos: string | null;
  caducidad: string | null;
  piezasFarmacia: number | null;
  existenciaAlmacenIntelisis: number | null;
  existenciaFarmaciaIntelisis: number | null;
  enHaero: boolean;
  enIntelisis: boolean;
}

export interface EntregaPaciente {
  fecha: string;
  folio: string;
  paciente: string;
  expediente: string | null;
  clave: string;
  lote: string;
  piezas: number;
  despachador: string;
  // SICOMED (entrega registrada en SICOMED) o Intelisis (baja de Farmacia anterior a SICOMED).
  fuente: 'HAERO' | 'Intelisis';
  // Médico de la receta (solo SICOMED).
  medico?: string | null;
  // Fuente de financiamiento de la baja de Intelisis (PEPS): "SAEAC · Donacion FONSABI 953 · orden …".
  financiamiento?: string | null;
  // Ventanilla, Quimioterapia, Hospitalización o Quirófano (null en las bajas de Intelisis).
  area?: string | null;
}

/** Periodo de las entregas a pacientes (aaaa-mm-dd, ambos días incluidos). */
export interface PeriodoTrazabilidad {
  desde?: string;
  hasta?: string;
}

export interface Trazabilidad {
  modo: 'LOTE' | 'EXPEDIENTE' | 'CURP' | 'NOMBRE' | 'RECETA';
  valor: string;
  recorrido: PasoRecorrido[];
  entregas: EntregaPaciente[];
  // Aviso de la consulta (p. ej. Intelisis no respondió); null si todo bien.
  aviso: string | null;
  // Solo por lote: compras de Intelisis con las que llegó y existencia de hoy en Intelisis.
  compras: CompraTrazabilidad[];
  existencias: ExistenciaTrazabilidad[];
  // Solo por lote (script de almacén): donaciones FONSABI/UNOPS con fuente, orden, remisión y rango de piezas PEPS.
  financiamiento?: EntradaFinanciamiento[];
  // Solo por lote: consumos con paciente capturados en Intelisis desde que se usa SICOMED; no se suman a las entregas.
  consumosIntelisis?: EntregaPaciente[];
}

export interface EntradaFinanciamiento {
  articulo: string;
  lote: string;
  entrada: string;
  // null = directa; "Conversion N" o "Cambio de lote X".
  via: string | null;
  fechaLlegada: string | null;
  cantidad: number;
  piezaDesde: number;
  piezaHasta: number;
  caducidad: string | null;
  fuente: string;
  ordenSuministro: string | null;
  remision: string | null;
  origenRemision: string | null;
  contrato: string | null;
  proveedor: string | null;
  concepto: string | null;
  costo: number | null;
  documentoPdf: string | null;
  entregaMismoDia: boolean;
  cartaCanje: string | null;
}

export interface CompraTrazabilidad {
  fecha: string | null;
  compra: string | null;
  origen: string | null;
  contrato: number | null;
  proveedor: string | null;
  clave: string;
  cantidad: number;
  caducidad: string | null;
  almacen: string | null;
}

export interface ExistenciaTrazabilidad {
  almacen: string;
  tipo: 'Almacén' | 'Farmacia';
  clave: string;
  cantidad: number;
}

// Quimioterapia (com.example.backend.farmacia.dto.QuimioterapiaDtos). Sin lote, sale el FEFO.
export interface RenglonQuimioRequest {
  textoMedico: string;
  clave: string;
  alternativa: string | null;
  usarAlternativa: boolean;
  // Obligatorio si se surte la alternativa y sí hay existencia de la principal.
  motivoAlternativa: string | null;
  dosis: string;
  piezas: number;
  lote: string | null;
  // Opcionales: dosis (ej. 280 mg) contra lo que trae cada frasco (ej. 300 mg) para el sobrante.
  dosisCantidad: number | null;
  dosisUnidad: string | null;
  contenidoPorPieza: number | null;
  destinoSobrante: 'MERMA' | 'RESGUARDO' | 'REMANENTE' | null;
  // Escaneo continuo: piezas por lote (deben sumar "piezas"); si viene, manda sobre "lote".
  lotes: { lote: string | null; piezas: number; codigo: string | null }[] | null;
  // No se entrega (sin existencia, o no se maneja y el paciente lo compra); lo demás sí.
  noSurtido: boolean;
  motivoNoSurtido: string | null;
  motivoParcial?: string | null;
  // Medicamento de la nota del que sale el renglón (para validar que sus claves sean del mismo laboratorio).
  grupo?: string | null;
}

// A qué clave pertenece el código de barras de una caja.
export interface PartidaEntradaDirecta {
  clave: string;
  lote: string;
  caducidad: string;
  piezas: number;
  codigo: string | null;
  ubicacion: string | null;
}

export interface EntradaDirectaRenglon {
  entrada: number;
  fecha: string;
  motivo: string | null;
  usuario: string;
  clave: string;
  nombre: string;
  lote: string;
  caducidad: string;
  piezas: number;
  piezasPorCaja?: number | null;
}

export interface CodigoMedicamento {
  codigo: string;
  clave: string;
  nombre: string;
}

// Solicitud de Oncología Médica leída de Intelisis. folio = el "Folio" de la hoja impresa.
export interface SolicitudQuimio {
  folio: number;
  fecha: string | null;
  fechaRequerida: string | null;
  estatus: string | null;
  expediente: string | null;
  paciente: string | null;
  servicioSolicita: string | null;
  medico: string | null;
  sesionesSurtidas: number;
  ultimaSesion: string | null;
  // Medicamentos de la nota: ENTREGADO, PENDIENTE (no se surtió) o POR_SURTIR.
  medicamentos: { nombre: string; estado: 'ENTREGADO' | 'PENDIENTE' | 'POR_SURTIR' }[];
  pendientes: number;
  // Si Oncología dio otra fecha: la de Intelisis (fechaRequerida ya es la nueva) y el motivo.
  fechaOriginal: string | null;
  motivoReprogramacion: string | null;
  // Lo que cambió el médico en la nota después del último surtido (vacío si nada o ya se revisó).
  cambiosNota?: string[];
  // La solicitud no trae nota: no hay medicamentos que leer.
  sinNota?: boolean;
}

// Números del día para los recuadros y las pastillas de filtro.
export interface ResumenQuimio {
  porSurtir: number;
  paraHoy: number;
  conPendientes: number;
  surtidasHoy: number;
}

// Clave del catálogo que puede ser la que escribió el médico (SICOMED solo sugiere; Farmacia confirma).
export interface ClaveSugerida {
  clave: string;
  nombre: string;
  forma: string | null;
  concentracion: string | null;
  contenidoPorPieza: number | null;
  unidadContenido: string | null;
  existencia: number;
  usadaAntes: boolean;
  // Laboratorios (proveedores) de la clave según sus códigos de barras; varias claves de un medicamento solo si comparten uno.
  proveedores?: string[];
  // Lotes vigentes en Farmacia, del que caduca primero (el que sale primero) al último.
  lotes?: { lote: string; caducidad: string | null; piezas: number }[];
}

export interface MedicamentoEnNota {
  texto: string;
  farmaco: string;
  dosisCantidad: number | null;
  dosisUnidad: string | null;
  claves: ClaveSugerida[];
  // Alternativa que solo se da si falta lo indicado ("EN CASO DE DESABASTO DE siNoHayDe DAR…").
  soloSiNoHay: boolean;
  siNoHayDe: string | null;
  // Diluyente o lavado (cloruro de sodio, glucosa…) junto por volumen; veces = bolsas.
  solucion: boolean;
  veces: number;
  // Farmacia no lo surte en Quimioterapia (vía oral, o aprepitant, palonosetrón…): solo se informa, viene sin claves.
  tableta?: boolean;
  motivoNoSurte?: string | null;
}

// El médico cambió la nota después del último surtido: qué cambió y contra qué sesión.
export interface CambioNotaQuimio {
  cambios: string[];
  sesion: number;
  folioEntrega: string;
  surtidoEn: string;
}

export interface SolicitudQuimioDetalle {
  solicitud: SolicitudQuimio;
  diagnostico: string | null;
  notas: string | null;
  medicamentos: MedicamentoEnNota[];
  // Lo último que se le surtió de quimioterapia al paciente (para repetir el ciclo).
  cicloAnterior: QuimioRegistrada | null;
  // null si la nota no cambió después de surtir (o Farmacia ya lo revisó).
  cambioNota?: CambioNotaQuimio | null;
  // Pedazos de la nota que SICOMED no pudo leer bien (dosis sin medicamento, mg/m2 sin dosis total).
  porRevisar?: { texto: string; motivo: string }[];
  // Quimio entregada al mismo paciente en los últimos días con otro folio (para no surtirla dos veces).
  otrasEntregas?: OtraEntregaQuimio[];
}

export interface OtraEntregaQuimio {
  folioSolicitud: string;
  sesion: number;
  folioEntrega: string;
  fecha: string;
  // La nota es igual a la de la solicitud que se está surtiendo.
  mismaNota: boolean;
  medicamentos: string[];
}

export interface EstadoQuimio {
  intelisisDisponible: boolean;
  leyendo: boolean;
  ultimaLectura: string | null;
  estatus: string | null;
  error: string | null;
  solicitudes: number;
}

export type FiltroQuimio = 'POR_SURTIR' | 'HOY' | 'CON_PENDIENTES' | 'SURTIDAS' | 'TODAS' | 'HISTORIAL';

// Sesiones ya surtidas de una solicitud (una solicitud puede cubrir varios ciclos).
export interface SesionesSolicitud {
  folio: string;
  pacienteExpediente: string | null;
  pacienteNombre: string | null;
  sesiones: QuimioRegistrada[];
}

export interface RegistrarQuimio {
  folio: string;
  expedienteSolicitud: string;
  nombreSolicitud: string;
  paciente: Paciente;
  expedienteCorregido: boolean;
  justificacionPaciente: string;
  notaMedico: string;
  renglones: RenglonQuimioRequest[];
  // Si Intelisis no responde: cómo se confirmó al paciente (expediente físico).
  justificacionSinIntelisis: string | null;
  fecha?: string | null;
  // Tratamiento de varios días o por ciclo: se vuelve a dar lo entregado en un día anterior de la misma solicitud.
  otroDiaDelTratamiento?: boolean;
  justificacionRepetida?: string;
}

export interface QuimioRegistrada {
  id: number;
  folio: string;
  sesion: number;
  expedienteSolicitud: string;
  pacienteNombre: string;
  pacienteExpediente: string;
  expedienteCorregido: boolean;
  justificacionPaciente: string | null;
  sinIntelisis: boolean;
  notaMedico: string | null;
  folioEntrega: string;
  fecha: string;
  surtio: string;
  // Solo en quimios registradas cuando había doble verificación.
  verifico: string | null;
  renglones: {
    textoMedico: string | null;
    claveIndicada: string;
    claveAlternativa: string | null;
    claveSurtida: string;
    medicamento: string;
    dosis: string;
    piezas: number;
    motivoAlternativa: string | null;
    dosisCantidad: number | null;
    dosisUnidad: string | null;
    contenidoPorPieza: number | null;
    sobrante: number | null;
    destinoSobrante: string | null;
    nombreIndicada: string;
    nombreAlternativa: string | null;
    noSurtido: boolean;
    motivoNoSurtido: string | null;
    motivoParcial?: string | null;
  }[];
  partidas: { clave: string; medicamento: string; lote: string; caducidad: string; entregada: number; devuelta: number }[] | null;
}

// "Cambiar clave": la misma clave con otra terminación, con sus piezas en Farmacia.
export interface ClaveHermana {
  clave: string;
  nombre: string;
  existencia: number;
}

export interface CambioClave {
  area: 'HOSPITALIZACION' | 'VENTANILLA' | 'QUIMIOTERAPIA';
  // Ingreso en Hospitalización, folio de la receta en Ventanilla.
  referencia: string;
  // La que escribió el médico (null si no trajo; entonces cuenta el nombre).
  claveOriginal: string | null;
  medicamento: string | null;
  claveNueva: string;
  paraTodos: boolean;
  motivo: string;
}

// Llamadas a /api/farmacia (Iteración 3). Supervisión solo puede usar las de consulta (GET).
@Injectable({ providedIn: 'root' })
export class FarmaciaApi {
  private readonly http = inject(HttpClient);
  private readonly session = inject(Session);
  private readonly base = `${API_BASE_URL}/farmacia`;

  private cabeceras() {
    return { headers: { Authorization: `Bearer ${this.session.obtenerToken()}` } };
  }

  // ---------- Cambiar clave (el médico escribió una que no es) ----------
  /** La misma clave con sus otras terminaciones (.00, .01, .02) y sus piezas en Farmacia. */
  clavesHermanas(clave: string): Observable<ClaveHermana[]> {
    return this.http.get<ClaveHermana[]>(`${this.base}/claves/hermanas`, { ...this.cabeceras(), params: { clave } });
  }

  /** Por cada clave sin existencia (o fuera del catálogo), la hermana que sí tiene: "¿Será la .01?". */
  sugerenciasClave(claves: string[]): Observable<Record<string, ClaveHermana>> {
    return this.http.post<Record<string, ClaveHermana>>(`${this.base}/claves/sugerencias`, claves, this.cabeceras());
  }

  cambiarClave(cambio: CambioClave): Observable<void> {
    return this.http.post<void>(`${this.base}/claves/cambiar`, cambio, this.cabeceras());
  }

  // ---------- Inventario (HU25, HU27, HU30) ----------
  /** Fecha real de surtidos de Ventanilla o Quimio guardados con otra (solo responsables). */
  cambiarFechaSurtido(entregas: number[], fecha: string, motivo: string): Observable<number> {
    return this.http.put<number>(`${this.base}/surtidos/fecha`, { entregas, fecha, motivo }, this.cabeceras());
  }

  /** Si el usuario puede corregir lotes (los responsables del inventario inicial). */
  puedoCorregirLotes(): Observable<boolean> {
    return this.http.get<boolean>(`${this.base}/existencias/puedo-corregir`, this.cabeceras());
  }

  /** Corrige número de lote, caducidad y piezas (solo responsables; con motivo). */
  corregirLote(loteId: number, correccion: { lote: string; caducidad: string; piezas: number; motivo: string }): Observable<LoteFarmacia> {
    return this.http.put<LoteFarmacia>(`${this.base}/existencias/${loteId}/correccion`, correccion, this.cabeceras());
  }

  /** Lotes para surtir con esa fecha: los de hoy y, si es un día anterior, los que caducaron después (sus piezas recuperables). */
  existenciasEl(dia: string): Observable<LoteFarmacia[]> {
    if (dia >= new Date().toLocaleDateString('en-CA')) return this.existencias();
    const caducados = this.http.get<LoteFarmacia[]>(`${this.base}/existencias/caducados-vigentes`, { ...this.cabeceras(), params: { dia } });
    return forkJoin([this.existencias(), caducados.pipe(catchError(() => of([] as LoteFarmacia[])))]).pipe(
      map(([hoy, antes]) => [...hoy, ...antes.map((l) => ({ ...l, caducoDespues: true }))]),
    );
  }

  existencias(): Observable<LoteFarmacia[]> {
    return this.http.get<LoteFarmacia[]>(`${this.base}/existencias`, this.cabeceras());
  }

  /** Lote que sale primero de la clave; null si no hay existencia disponible. */
  loteFefo(clave: string): Observable<LoteFarmacia | null> {
    return this.http.get<LoteFarmacia | null>(`${this.base}/existencias/fefo`, { ...this.cabeceras(), params: { clave } });
  }

  // ---------- Inventario inicial por conteo (HU25) ----------
  // El mismo conteo sirve a Almacén (en cajas) y a Farmacia (en piezas); cada rol solo puede usar el suyo.
  conteoInicial(area: AreaConteo = 'farmacia'): Observable<EstadoConteo> {
    return this.http.get<EstadoConteo>(`${API_BASE_URL}/${area}/conteo-inicial`, this.cabeceras());
  }

  /** Reporte "Inventario" del conteo (con correcciones, fuente e importe); tarda porque consulta Intelisis por lote. */
  /** HU58: estante → folio de inventario (INV-001…). */
  foliosEstante(area: AreaConteo = 'farmacia'): Observable<Record<string, string>> {
    return this.http.get<Record<string, string>>(`${API_BASE_URL}/${area}/conteo-inicial/folios-estante`, this.cabeceras());
  }

  reporteInventario(area: AreaConteo = 'farmacia'): Observable<import('./inventario/alta-inicial/reporte-inventario').ReporteInventario> {
    return this.http.get<import('./inventario/alta-inicial/reporte-inventario').ReporteInventario>(`${API_BASE_URL}/${area}/conteo-inicial/reporte`, this.cabeceras());
  }

  /** Pasa el renglón a otro estante ('' = sin estante); si ahí ya estaba el lote, se juntan y se suman las piezas. */
  moverEnConteo(id: number, ubicacion: string, area: AreaConteo = 'farmacia'): Observable<RenglonConteo> {
    return this.http.put<RenglonConteo>(`${API_BASE_URL}/${area}/conteo-inicial/renglones/${id}/ubicacion`, { ubicacion }, this.cabeceras());
  }

  /** Cambia el nombre de un estante ('' = sin estante); los lotes que ya estén en el nuevo se juntan. */
  renombrarEstante(actual: string, nuevo: string, area: AreaConteo = 'farmacia'): Observable<EstadoConteo> {
    return this.http.put<EstadoConteo>(`${API_BASE_URL}/${area}/conteo-inicial/estantes`, { actual, nuevo }, this.cabeceras());
  }

  /** Clave de un código: del catálogo o de lo ya escaneado en el conteo de Almacén o de Farmacia. */
  claveEnConteo(codigo: string, area: AreaConteo = 'farmacia'): Observable<{ clave: string; nombre: string }> {
    return this.http.get<{ clave: string; nombre: string }>(`${API_BASE_URL}/${area}/conteo-inicial/codigos/${encodeURIComponent(codigo)}`, this.cabeceras());
  }

  /** Almacén: piezas que debería haber de cada lote ("CLAVE|LOTE") según Intelisis, menos lo que ya tiene Farmacia. */
  sugeridasConteoAlmacen(): Observable<Record<string, number>> {
    return this.http.get<Record<string, number>>(`${API_BASE_URL}/almacen/conteo-inicial/sugeridas`, this.cabeceras());
  }

  lotesParaConteo(clave: string, area: AreaConteo = 'farmacia'): Observable<LoteIntelisisConteo[]> {
    return this.http.get<LoteIntelisisConteo[]>(`${API_BASE_URL}/${area}/conteo-inicial/lotes`, { ...this.cabeceras(), params: { clave } });
  }

  /** Escanear otra vez el mismo lote en el mismo estante no lo duplica: regresa el mismo renglón. */
  registrarEnConteo(nuevo: NuevoRenglonConteo, area: AreaConteo = 'farmacia'): Observable<RenglonConteo> {
    return this.http.post<RenglonConteo>(`${API_BASE_URL}/${area}/conteo-inicial/renglones`, nuevo, this.cabeceras());
  }

  /** Verificación antes de guardar: corrige clave, lote o caducidad (en Almacén la caducidad sale de Intelisis). */
  corregirRenglonConteo(id: number, correccion: { clave: string; lote: string; caducidad: string | null }, area: AreaConteo = 'farmacia'): Observable<RenglonConteo> {
    return this.http.put<RenglonConteo>(`${API_BASE_URL}/${area}/conteo-inicial/renglones/${id}`, correccion, this.cabeceras());
  }

  contarRenglon(id: number, cantidad: number, area: AreaConteo = 'farmacia'): Observable<RenglonConteo> {
    return this.http.put<RenglonConteo>(`${API_BASE_URL}/${area}/conteo-inicial/renglones/${id}/cantidad`, { cantidad }, this.cabeceras());
  }

  quitarDelConteo(id: number, area: AreaConteo = 'farmacia'): Observable<void> {
    return this.http.delete<void>(`${API_BASE_URL}/${area}/conteo-inicial/renglones/${id}`, this.cabeceras());
  }

  /** Corrige un renglón ya guardado (piezas en Farmacia, cajas en Almacén); a la existencia solo se le suma o resta la diferencia. */
  corregirConteoGuardado(id: number, cantidad: number, motivo: string, area: AreaConteo = 'farmacia'): Observable<LoteFarmacia | RenglonConteo> {
    return this.http.put<LoteFarmacia | RenglonConteo>(`${API_BASE_URL}/${area}/conteo-inicial/renglones/${id}/cantidad-guardada`, { cantidad, motivo }, this.cabeceras());
  }

  /** Pasa a Existencias (o al inventario de Almacén) lo ya contado y el conteo sigue abierto para lo que falta. */
  guardarContado(area: AreaConteo = 'farmacia'): Observable<EstadoConteo> {
    return this.http.post<EstadoConteo>(`${API_BASE_URL}/${area}/conteo-inicial/guardar-contado`, {}, this.cabeceras());
  }

  /** Da de alta todo el conteo (todo o nada) y cierra el inventario inicial para siempre. */
  guardarInventarioInicial(area: AreaConteo = 'farmacia'): Observable<EstadoConteo> {
    return this.http.post<EstadoConteo>(`${API_BASE_URL}/${area}/conteo-inicial/cerrar`, {}, this.cabeceras());
  }

  // ---------- Recepción (HU26) ----------
  porRecibir(): Observable<DespachoPorRecibir[]> {
    return this.http.get<DespachoPorRecibir[]>(`${this.base}/recepciones/pendientes`, this.cabeceras());
  }

  recibir(solicitudId: number, partidas: { movimientoId: number; cajasRecibidas: number }[], motivo: string, ubicacion: string): Observable<Recepcion> {
    return this.http.post<Recepcion>(`${this.base}/recepciones`, { solicitudId, partidas, motivo, ubicacion }, this.cabeceras());
  }

  /** Estantes que ya existen en Farmacia (para sugerirlos al escribir). */
  estantesFarmacia(): Observable<string[]> {
    return this.http.get<string[]>(`${this.base}/existencias/estantes`, this.cabeceras());
  }

  /** Pasa un lote a otro estante (queda quién, cuándo y de dónde a dónde). */
  cambiarEstante(loteId: number, ubicacion: string): Observable<LoteFarmacia> {
    return this.http.put<LoteFarmacia>(`${this.base}/existencias/${loteId}/ubicacion`, { ubicacion }, this.cabeceras());
  }

  recepciones(conDiferencia = false): Observable<Recepcion[]> {
    return this.http.get<Recepcion[]>(`${this.base}/recepciones`, { ...this.cabeceras(), params: { conDiferencia } });
  }

  // ---------- Entregas (HU28, HU29) ----------
  buscarPacientes(modo: 'EXPEDIENTE' | 'NOMBRE' | 'CURP', valor: string): Observable<Paciente[]> {
    const params: Record<string, string> = { [modo.toLowerCase()]: valor };
    return this.http.get<Paciente[]>(`${this.base}/pacientes`, { ...this.cabeceras(), params });
  }

  /** Lo que el paciente recibió en Farmacia en los últimos días (para no entregar dos veces). */
  entregasRecientes(expediente: string, dias = 30): Observable<EntregaReciente[]> {
    return this.http.get<EntregaReciente[]>(`${this.base}/pacientes/${encodeURIComponent(expediente)}/entregas-recientes`, {
      ...this.cabeceras(),
      params: { dias },
    });
  }

  recetasDelPaciente(expediente: string): Observable<RecetaIntelisis[]> {
    return this.http.get<RecetaIntelisis[]>(`${this.base}/pacientes/${encodeURIComponent(expediente)}/recetas`, this.cabeceras());
  }

  recetaDeIntelisis(folio: string): Observable<RecetaIntelisis> {
    return this.http.get<RecetaIntelisis>(`${this.base}/recetas-intelisis/${encodeURIComponent(folio)}`, this.cabeceras());
  }

  entregasPrevias(expediente: string, claves: string[], excluirReceta?: string, dias?: number): Observable<EntregaPrevia[]> {
    const params: Record<string, string> = { expediente, claves: claves.join(',') };
    if (excluirReceta) params['excluirReceta'] = excluirReceta;
    if (dias) params['dias'] = String(dias);
    return this.http.get<EntregaPrevia[]>(`${this.base}/entregas/previas`, { ...this.cabeceras(), params });
  }

  /** Alta por devolución de stock (con o sin paciente); responde la hoja de alta. */
  registrarAlta(alta: NuevaAlta): Observable<{ folio: number }[]> {
    return this.http.post<{ folio: number }[]>(`${this.base}/altas`, alta, this.cabeceras());
  }

  altasDelDia(dia: string): Observable<AltaResumen[]> {
    return this.http.get<AltaResumen[]>(`${this.base}/altas`, { ...this.cabeceras(), params: { dia } });
  }

  /** Censo de folios internos (área vacía = todas). */
  censo(desde: string, hasta: string, area: string): Observable<import('./hojas-baja/censo-excel').RenglonCenso[]> {
    const params: Record<string, string> = { desde, hasta };
    if (area) params['area'] = area;
    return this.http.get<import('./hojas-baja/censo-excel').RenglonCenso[]>(`${this.base}/censo`, { ...this.cabeceras(), params });
  }

  /** Surtidos de todas las áreas entre dos días, para reimprimir su hoja de baja. */
  historialSurtidos(desde: string, hasta: string, area: string, buscar: string): Observable<SurtidoHistorial[]> {
    const params: Record<string, string> = { desde, hasta };
    if (area) params['area'] = area;
    if (buscar.trim()) params['buscar'] = buscar.trim();
    return this.http.get<SurtidoHistorial[]>(`${this.base}/entregas/historial`, { ...this.cabeceras(), params });
  }

  registrarEntrega(entrega: EntregaRequest): Observable<EntregaRegistrada> {
    return this.http.post<EntregaRegistrada>(`${this.base}/entregas`, entrega, this.cabeceras());
  }

  recetas(estados = 'PARCIAL,NO_DISPENSADA'): Observable<Receta[]> {
    return this.http.get<Receta[]>(`${this.base}/recetas`, { ...this.cabeceras(), params: { estado: estados } });
  }

  /** Reabre una receta de Ventanilla ya surtida con las mismas cantidades (queda el motivo, quién y cuándo). */
  resurtirReceta(folio: string, motivo: string): Observable<Receta> {
    return this.http.post<Receta>(`${this.base}/recetas/${encodeURIComponent(folio)}/resurtir`, { motivo }, this.cabeceras());
  }

  /** Receta de antes de HAERO: lo que falta ya se entregó antes (anotado en la hoja). Queda surtida; no mueve inventario. */
  cerrarRecetaAntesHaero(folio: string, motivo: string): Observable<Receta> {
    return this.http.post<Receta>(`${this.base}/recetas/${encodeURIComponent(folio)}/cerrar-antes-haero`, { motivo }, this.cabeceras());
  }

  receta(folio: string): Observable<Receta> {
    return this.http.get<Receta>(`${this.base}/recetas/${encodeURIComponent(folio)}`, this.cabeceras());
  }

  /** Claves de la receta de Intelisis que no quedaron guardadas (se quitaron en otra visita sin motivo). */
  clavesNoGuardadas(folio: string): Observable<ClaveNoGuardada[]> {
    return this.http.get<ClaveNoGuardada[]>(`${this.base}/recetas/${encodeURIComponent(folio)}/claves-no-guardadas`, this.cabeceras());
  }

  clavesPendientes(): Observable<ClavePendiente[]> {
    return this.http.get<ClavePendiente[]>(`${this.base}/recetas/claves-pendientes`, this.cabeceras());
  }

  // ---------- Devoluciones (HU34) ----------
  buscarEntregas(buscar: string): Observable<EntregaEncontrada[]> {
    return this.http.get<EntregaEncontrada[]>(`${this.base}/entregas`, { ...this.cabeceras(), params: { buscar } });
  }

  registrarDevolucion(
    entregaId: number,
    motivo: string,
    partidas: { partidaId: number; piezas: number; danado: boolean; verificacion: 'ESCANEO' | 'MANUAL' }[],
    // true = la receta se canceló (queda cerrada); false = error al despachar (lo devuelto vuelve a quedar pendiente).
    cancelarReceta = false,
  ): Observable<Devolucion[]> {
    return this.http.post<Devolucion[]>(`${this.base}/devoluciones`, { entregaId, motivo, partidas, cancelarReceta }, this.cabeceras());
  }

  devolucionesDelDia(dia?: string): Observable<Devolucion[]> {
    const params: Record<string, string> = dia ? { dia } : {};
    return this.http.get<Devolucion[]>(`${this.base}/devoluciones`, { ...this.cabeceras(), params });
  }

  // Devoluciones de un periodo (yyyy-MM-dd, los dos días incluidos).
  devolucionesPeriodo(desde: string, hasta: string): Observable<Devolucion[]> {
    return this.http.get<Devolucion[]>(`${this.base}/devoluciones`, { ...this.cabeceras(), params: { desde, hasta } });
  }

  // ---------- Bajas (HU35) ----------
  bajas(): Observable<Baja[]> {
    return this.http.get<Baja[]>(`${this.base}/bajas`, this.cabeceras());
  }

  sugeridosParaBaja(): Observable<LoteFarmacia[]> {
    return this.http.get<LoteFarmacia[]>(`${this.base}/bajas/sugeridas`, this.cabeceras());
  }

  /** Claves con menos existencia vigente de la que cubre los días de cobertura (mínimo de Farmacia). */
  bajoMinimo(): Observable<StockMinimoFarmacia> {
    return this.http.get<StockMinimoFarmacia>(`${this.base}/existencias/bajo-minimo`, this.cabeceras());
  }

  // Acta de caducados y dañados que Farmacia entrega a Almacén.
  pendientesActa(): Observable<PendienteActa[]> {
    return this.http.get<PendienteActa[]>(`${this.base}/actas-caducos/pendientes`, this.cabeceras());
  }

  actasCaducos(): Observable<ActaCaducos[]> {
    return this.http.get<ActaCaducos[]>(`${this.base}/actas-caducos`, this.cabeceras());
  }

  crearActa(bajaIds: number[], observaciones: string): Observable<ActaCaducos> {
    return this.http.post<ActaCaducos>(`${this.base}/actas-caducos`, { bajaIds, observaciones }, this.cabeceras());
  }

  /** Deshace un acta mal armada que Almacén no ha recibido; sus bajas vuelven a pendientes (queda a nombre de quien lo hace). */
  deshacerActa(id: number, motivo: string): Observable<ActaCaducos> {
    return this.http.post<ActaCaducos>(`${this.base}/actas-caducos/${id}/deshacer`, { motivo }, this.cabeceras());
  }

  /** Baja de varios lotes a la vez (todo o nada), con el mismo motivo, el porqué y la fecha. */
  registrarBajas(partidas: { loteId: number; piezas: number }[], motivo: MotivoBaja, detalle: string, fecha: string): Observable<Baja[]> {
    return this.http.post<Baja[]>(`${this.base}/bajas/varias`, { partidas, motivo, detalle, fecha }, this.cabeceras());
  }

  // fecha: día en que pasó (AAAA-MM-DD); si se captura tarde puede ser de días anteriores.
  registrarBaja(loteId: number, piezas: number, motivo: MotivoBaja, detalle: string, fecha?: string): Observable<Baja> {
    return this.http.post<Baja>(`${this.base}/bajas`, { loteId, piezas, motivo, detalle, fecha }, this.cabeceras());
  }

  // ---------- Baja en Intelisis (HU31, HU32) ----------
  // hasta: último día del periodo (sin él, solo ese día).
  private periodo(dia: string, hasta?: string): string {
    return hasta && hasta !== dia ? `?hasta=${hasta}` : '';
  }

  corte(dia: string, hasta?: string): Observable<CorteDia> {
    return this.http.get<CorteDia>(`${this.base}/cortes/${dia}${this.periodo(dia, hasta)}`, this.cabeceras());
  }

  marcarDadoDeBaja(dia: string, folioIntelisis: string, hasta?: string): Observable<CorteDia> {
    return this.http.post<CorteDia>(`${this.base}/cortes/${dia}/baja${this.periodo(dia, hasta)}`, { folioIntelisis }, this.cabeceras());
  }

  verificar(dia: string, hasta?: string): Observable<Verificacion> {
    return this.http.post<Verificacion>(`${this.base}/cortes/${dia}/verificar${this.periodo(dia, hasta)}`, {}, this.cabeceras());
  }

  csvDelCorte(dia: string, hasta?: string): Observable<Blob> {
    return this.http.get(`${this.base}/cortes/${dia}/csv${this.periodo(dia, hasta)}`, { ...this.cabeceras(), responseType: 'blob' });
  }

  // ---------- Seguridad del paciente: alto riesgo y red fría ----------
  /** altoRiesgo null = volver a lo que dice Intelisis. */
  // ---------- Quimioterapia ----------
  /** Enlaza el código de la caja a una clave que se dio de alta sin código. */
  enlazarCodigo(codigo: string, clave: string): Observable<void> {
    return this.http.post<void>(`${this.base}/codigos`, { codigo, clave }, this.cabeceras());
  }

  /** Entrada directa: medicamento que llegó a Farmacia sin despacho de Almacén en SICOMED. */
  registrarEntradaDirecta(partidas: PartidaEntradaDirecta[], motivo: string): Observable<{ lotes: number; piezas: number }> {
    return this.http.post<{ lotes: number; piezas: number }>(`${this.base}/entrada-directa`, { partidas, motivo }, this.cabeceras());
  }

  entradasDirectas(): Observable<EntradaDirectaRenglon[]> {
    return this.http.get<EntradaDirectaRenglon[]>(`${this.base}/entrada-directa`, this.cabeceras());
  }

  /** Todas las entradas directas de un periodo (para descargar). Sin fechas: todas. */
  entradasDirectasPeriodo(desde: string, hasta: string): Observable<EntradaDirectaRenglon[]> {
    const p = new URLSearchParams();
    if (desde) p.set('desde', desde);
    if (hasta) p.set('hasta', hasta);
    return this.http.get<EntradaDirectaRenglon[]>(`${this.base}/entrada-directa/periodo?${p}`, this.cabeceras());
  }

  /** Clave a la que pertenece un código de barras de caja; error 404 si todavía no se conoce. */
  codigoMedicamento(codigo: string): Observable<CodigoMedicamento> {
    return this.http.get<CodigoMedicamento>(`${this.base}/codigos/${encodeURIComponent(codigo)}`, this.cabeceras());
  }

  registrarQuimio(datos: RegistrarQuimio): Observable<QuimioRegistrada> {
    return this.http.post<QuimioRegistrada>(`${this.base}/quimioterapia`, datos, this.cabeceras());
  }

  sesionesQuimio(folio: string): Observable<SesionesSolicitud> {
    return this.http.get<SesionesSolicitud>(`${this.base}/quimioterapia/solicitudes/${encodeURIComponent(folio)}`, this.cabeceras());
  }

  /** Surtidas: sin filtros, las últimas 30; dia = AAAA-MM-DD; buscar = folio, expediente o nombre. */
  quimiosRecientes(dia = '', buscar = ''): Observable<QuimioRegistrada[]> {
    const params: Record<string, string> = { ...(dia ? { dia } : {}), ...(buscar.trim() ? { buscar: buscar.trim() } : {}) };
    return this.http.get<QuimioRegistrada[]>(`${this.base}/quimioterapia`, { ...this.cabeceras(), params });
  }

  /** Historial de cualquier año (Intelisis en el momento): solo consulta y reprogramar. buscar: folio o expediente. */
  historialQuimio(buscar = '', desde = '', hasta = ''): Observable<SolicitudQuimio[]> {
    const params: Record<string, string> = {
      ...(buscar.trim() ? { buscar: buscar.trim() } : {}),
      ...(desde ? { desde } : {}),
      ...(hasta ? { hasta } : {}),
    };
    return this.http.get<SolicitudQuimio[]>(`${this.base}/quimioterapia/historial`, { ...this.cabeceras(), params });
  }

  /** Solicitudes de Oncología Médica leídas de Intelisis. buscar: folio de la hoja, expediente o nombre. */
  solicitudesQuimio(filtro: FiltroQuimio, buscar = '', desde = '', hasta = '', medico = ''): Observable<SolicitudQuimio[]> {
    const params: Record<string, string> = {
      filtro,
      ...(buscar.trim() ? { buscar: buscar.trim() } : {}),
      ...(desde ? { desde } : {}),
      ...(hasta ? { hasta } : {}),
      ...(medico ? { medico } : {}),
    };
    return this.http.get<SolicitudQuimio[]>(`${this.base}/quimioterapia/intelisis`, { ...this.cabeceras(), params });
  }

  /** Números del día: por surtir, para hoy, con pendientes y surtidas hoy. */
  resumenQuimio(): Observable<ResumenQuimio> {
    return this.http.get<ResumenQuimio>(`${this.base}/quimioterapia/resumen`, this.cabeceras());
  }

  /** Médicos con solicitudes de quimio en los últimos 6 meses. */
  medicosQuimio(): Observable<string[]> {
    return this.http.get<string[]>(`${this.base}/quimioterapia/medicos`, this.cabeceras());
  }

  /** El paciente no puede pasar: nueva fecha (AAAA-MM-DD) que dio Oncología Médica y el motivo. */
  reprogramarQuimio(folio: number, fechaNueva: string, motivo: string): Observable<SolicitudQuimio> {
    return this.http.post<SolicitudQuimio>(`${this.base}/quimioterapia/solicitudes/${folio}/reprogramar`, { fechaNueva, motivo }, this.cabeceras());
  }

  /** Datos extra de Intelisis para la hoja "Solicitud de procedimiento" (vacío si Intelisis no responde). */
  formatoQuimio(folio: string | number): Observable<Record<string, string>> {
    return this.http.get<Record<string, string>>(`${this.base}/quimioterapia/intelisis/${encodeURIComponent(String(folio))}/formato`, this.cabeceras());
  }

  solicitudQuimio(folio: string | number): Observable<SolicitudQuimioDetalle> {
    return this.http.get<SolicitudQuimioDetalle>(`${this.base}/quimioterapia/intelisis/${encodeURIComponent(String(folio))}`, this.cabeceras());
  }

  /** El médico cambió la nota después de surtir: Farmacia dice qué se hizo y el aviso se quita. */
  revisarNotaQuimio(folio: string | number, decision: string): Observable<SolicitudQuimioDetalle> {
    return this.http.post<SolicitudQuimioDetalle>(`${this.base}/quimioterapia/solicitudes/${encodeURIComponent(String(folio))}/nota-revisada`,
      { decision }, this.cabeceras());
  }

  /** Una clave con lo que trae cada pieza ("+ Agregar otro medicamento"); solucion = bolsa de la nota (en ml). */
  claveQuimio(clave: string, solucion: boolean): Observable<ClaveSugerida> {
    return this.http.get<ClaveSugerida>(`${this.base}/quimioterapia/claves/${encodeURIComponent(clave)}?solucion=${solucion}`, this.cabeceras());
  }

  estadoQuimio(): Observable<EstadoQuimio> {
    return this.http.get<EstadoQuimio>(`${this.base}/quimioterapia/estado`, this.cabeceras());
  }


  // ---------- Trazabilidad (HU33) ----------
  trazabilidadPorLote(lote: string, clave?: string, periodo?: PeriodoTrazabilidad): Observable<Trazabilidad> {
    const params: Record<string, string> = clave ? { lote, clave } : { lote };
    return this.http.get<Trazabilidad>(`${this.base}/trazabilidad`, { ...this.cabeceras(), params: { ...params, ...periodo } });
  }

  /** Lotes de un medicamento (clave o nombre) o de un número de lote, en SICOMED y en Intelisis. */
  trazabilidadLotes(q: string): Observable<LoteTrazable[]> {
    return this.http.get<LoteTrazable[]>(`${this.base}/trazabilidad/lotes`, { ...this.cabeceras(), params: { q } });
  }

  /** Por nombre del paciente o por su CURP. */
  trazabilidadPorPaciente(paciente: string, periodo?: PeriodoTrazabilidad): Observable<Trazabilidad> {
    return this.http.get<Trazabilidad>(`${this.base}/trazabilidad`, { ...this.cabeceras(), params: { paciente, ...periodo } });
  }

  /** Por folio de receta de Intelisis: la receta y lo que Farmacia le dio al paciente para surtirla. */
  trazabilidadPorReceta(receta: string): Observable<Trazabilidad> {
    return this.http.get<Trazabilidad>(`${this.base}/trazabilidad`, { ...this.cabeceras(), params: { receta } });
  }

  trazabilidadPorExpediente(expediente: string, periodo?: PeriodoTrazabilidad): Observable<Trazabilidad> {
    return this.http.get<Trazabilidad>(`${this.base}/trazabilidad`, { ...this.cabeceras(), params: { expediente, ...periodo } });
  }
}
