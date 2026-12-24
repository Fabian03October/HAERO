import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { API_BASE_URL } from '../api-config';
import { Session } from '../auth/session';

// Tipos copiados de los DTOs del backend (com.example.backend.hospitalizacion.dto).
// Los datos salen de la lectura de Intelisis que SICOMED hace cada 5 minutos.

export interface AreaHospitalizacion {
  central: string;
  nombre: string;
  camas: number;
  ocupadas: number;
  libres: number;
  pacientes: number;
  // Camas con novedades que este usuario no ha visto.
  conNovedades: number;
}

export interface PacienteInternado {
  idIngreso: number;
  nombre: string | null;
  expediente: string | null;
  servicio: string | null;
  fechaIngreso: string | null;
  diasInternado: number | null;
  medicamentosActivos: number;
}

export type EstadoCama = 'LIBRE' | 'OCUPADA';

export interface CamaHospitalizacion {
  espacio: string;
  nombre: string | null;
  tipo: string | null;
  central: string;
  estado: EstadoCama;
  // Normalmente uno; puede haber más (sillones de urgencias o registros sin cerrar en Intelisis).
  pacientes: PacienteInternado[];
  novedades: number;
}

export interface MedicamentoIndicado {
  id: number;
  clave: string | null;
  medicamento: string | null;
  descripcion: string;
  dosis: number | null;
  unidad: string | null;
  via: string | null;
  cada: number | null;
  cadaUnidad: string | null;
  indicadoEn: string | null;
  activo: boolean;
  suspendidoEn: string | null;
}

export type TipoEvento = 'INGRESO' | 'EGRESO' | 'CAMBIO_CAMA' | 'MEDICAMENTO_NUEVO' | 'MEDICAMENTO_SUSPENDIDO' | 'MEDICAMENTO_MODIFICADO';

export interface EventoHospitalizacion {
  id: number;
  fecha: string;
  tipo: TipoEvento;
  espacio: string | null;
  central: string | null;
  paciente: string | null;
  detalle: string;
  visto: boolean;
  // Médico que indicó, cambió o suspendió.
  medico: string | null;
}

export interface DetalleCama {
  cama: CamaHospitalizacion;
  pacientes: { paciente: PacienteInternado; medicamentos: MedicamentoIndicado[] }[];
  actualizaciones: EventoHospitalizacion[];
  sincronizadoEn: string | null;
  // Ya salieron de esta cama en los últimos 15 días.
  anteriores: { idIngreso: number; paciente: string | null; expediente: string | null; ingreso: string | null; egreso: string | null; ahoraEn: string | null; sigueInternado: boolean }[];
}

export interface EstadoHospitalizacion {
  intelisisDisponible: boolean;
  enCurso: boolean;
  ultimaLectura: string | null;
  estatus: string | null;
  error: string | null;
  camas: number;
  internados: number;
}

// Carrito del día (lo surte Farmacia en /api/farmacia/carrito).
export type EstadoLinea = 'PENDIENTE' | 'SURTIDO' | 'SUSPENDIDO';

export interface LineaCarrito {
  clave: string | null;
  medicamento: string | null;
  // Con clave del catálogo; sin ella solo se muestra.
  enCatalogo: boolean;
  // Referencia para el despachador (la cantidad la captura él): "1 GRAMO INTRAVENOSA c/8 horas".
  posologia: string | null;
  dosis24h: number | null;
  // Piezas del día (dosis ÷ lo que trae cada pieza × dosis en 24 h); null si no se puede saber.
  piezasDia: number | null;
  // Ya surtidas hoy en un carrito terminado (otra tanda): solo aviso.
  surtidasAntes: number;
  // Es una solución: admite "Surtir aditivo" (ej. cloruro de potasio).
  solucion: boolean;
  // La clave que escribió el médico (null si no trae); distinta de "clave" si Farmacia la cambió.
  claveIndicada: string | null;
  entregadas: number;
  estado: EstadoLinea;
  indicadoEn: string | null;
  // Lotes entregados hoy: "A123 (3), B456 (1)".
  lotes: string | null;
  // Se indicó hoy después de la hora de corte (1:00 p.m.): se surte si urge; si no, mañana.
  despuesDelCierre: boolean;
  // Se indicó ayer y no se surtió.
  pendienteDeAyer: boolean;
  // Hoy le cambiaron la dosis, la vía o la frecuencia (solo aviso).
  modificado: boolean;
  // Cuándo y qué médico lo canceló (SUSPENDIDO = se canceló después de meterlo al carrito).
  canceladoEn: string | null;
  canceladoPor: string | null;
}

/** Historial de la cama (últimos 7 días): lo que tocaba surtir cada día y cómo quedó. */
export interface HistorialCama {
  idIngreso: number;
  espacio: string;
  paciente: string | null;
  expediente: string | null;
  // Del más reciente al más antiguo; surtidasDespues = pendientes de ese día que se surtieron otro día.
  dias: { dia: string; lineas: LineaCarrito[]; surtidasDespues: string[] }[];
  // Todas las indicaciones desde que ingresó (activas y suspendidas), de la más nueva a la más vieja.
  indicaciones: IndicacionEstancia[];
}

/** Surtido guardado en un día anterior: con esto se abre su hoja de paciente. */
export interface SurtidoDiaAnterior {
  central: string;
  dia: string;
  ingreso: number;
  cierre: string;
  bajaVolumen: number;
}

export interface IndicacionEstancia {
  indicado: string | null;
  clave: string | null;
  medicamento: string;
  posologia: string | null;
  activo: boolean;
  suspendido: string | null;
  folio: number | null;
  // Piezas de esa clave surtidas por SICOMED en toda la estancia.
  piezasSurtidas: number;
  // Cada entrega de esa clave: día de su hoja, cuándo se capturó, piezas y quién la dio (lo más nuevo primero).
  surtidos: { dia: string; registrado: string; piezas: number; usuario: string }[];
  // La que escribió el médico; clave es la que se surte (cambia con "Cambiar clave").
  claveIndicada?: string | null;
}

/** Llave de una indicación para elegirla al imprimir (igual en el historial y en la hoja). */
export function llaveIndicacion(clave: string | null, medicamento: string | null, folio: number | null): string {
  return `${clave ?? medicamento ?? ''}|${folio ?? ''}`;
}

export interface CamaCarrito {
  espacio: string;
  idIngreso: number;
  paciente: string | null;
  expediente: string | null;
  lineas: LineaCarrito[];
  // Ya no está en cama (alta, defunción, ingreso cancelado) pero hoy se le surtió algo.
  egresado: boolean;
  motivoEgreso: string | null;
}

export interface Carrito {
  central: string;
  dia: string;
  // Lo indicado de 00:00 a esta hora es el carrito del día; después, "después del carrito".
  horaCorte: string;
  lineas: number;
  surtidas: number;
  // Cuándo y quién cerró el carrito de hoy; null si sigue abierto.
  cerradoEn: string | null;
  cerradoPor: string | null;
  camas: CamaCarrito[];
}

export interface CandidatoCarrito {
  idIngreso: number;
  espacio: string;
  paciente: string | null;
  sugeridas: number;
  entregadas: number;
  // Propuesto como aditivo de una solución activa: su clave y nombre.
  aditivoDe?: string | null;
  aditivoNombre?: string | null;
}

export interface EscaneoCarrito {
  clave: string;
  medicamento: string;
  lote: string | null;
  candidatos: CandidatoCarrito[];
}

export interface SurtidoCarrito {
  folioEntrega: string | null;
  partidas: { lote: string; entregada: number }[];
  linea: LineaCarrito;
}

// Hoja "Indicaciones médicas activas" (igual a la de Intelisis).
export interface MedicamentoHoja {
  clave: string | null;
  descripcion: string | null;
  indicacion: string;
  nota: string | null;
  externo: boolean;
  folio: number | null;
}

export interface MedicoHoja {
  nombre: string | null;
  cedula: string | null;
  especialidad: string | null;
}

export interface HojaIndicaciones {
  idIngreso: number;
  paciente: string | null;
  sexo: string | null;
  edad: string | null;
  fechaNacimiento: string | null;
  expediente: string | null;
  cama: string;
  area: string;
  fechaImpresion: string;
  indicacionesGenerales: string[];
  medicamentosPorHorario: MedicamentoHoja[];
  medicamentosPorInfusion: MedicamentoHoja[];
  desayuno: string | null;
  comida: string | null;
  cena: string | null;
  medicoTratante: MedicoHoja | null;
  medicoAdscrito: MedicoHoja | null;
  // false: Intelisis no respondió y la hoja sale sin indicaciones generales, dieta ni médicos.
  intelisisDisponible: boolean;
}

// Hoja de baja propia de SICOMED (mismo acomodo que "Consumo Farmacia").
export interface PartidaBaja {
  articulo: string;
  descripcion: string;
  cantidad: number;
  lote: string;
  caducidad: string;
  precio: number | null;
  total: number | null;
  unidad: string | null;
  // Piezas distintas a la dosis del día: revisar después (solo en la hoja por paciente).
  revisar: boolean;
}

export interface HojaBaja {
  folio: number;
  // Como se imprime: 00012-M.
  folioTexto: string;
  dia: string;
  fecha: string;
  paciente: string | null;
  expediente: string | null;
  cama: string | null;
  area: string;
  observaciones: string;
  partidas: PartidaBaja[];
  totalPiezas: number;
  total: number | null;
  surtio: string;
  preciosDeIntelisis: boolean;
  // null en la baja por volumen (total del área, la que se captura en Intelisis).
  idIngreso: number | null;
}

// Llamadas a /api/hospitalizacion (Farmacia y Supervisión, con las políticas aceptadas).
@Injectable({ providedIn: 'root' })
export class HospitalizacionApi {
  private readonly http = inject(HttpClient);
  private readonly session = inject(Session);
  private readonly base = `${API_BASE_URL}/hospitalizacion`;

  private cabeceras() {
    return { headers: { Authorization: `Bearer ${this.session.obtenerToken()}` } };
  }

  areas(): Observable<AreaHospitalizacion[]> {
    return this.http.get<AreaHospitalizacion[]>(`${this.base}/areas`, this.cabeceras());
  }

  /** Pacientes en todas las áreas por nombre, expediente o cama (mínimo 3 letras). */
  buscarCamas(buscar: string): Observable<CamaHospitalizacion[]> {
    return this.http.get<CamaHospitalizacion[]>(`${this.base}/camas`, { ...this.cabeceras(), params: { buscar } });
  }

  camas(central: string): Observable<CamaHospitalizacion[]> {
    return this.http.get<CamaHospitalizacion[]>(`${this.base}/areas/${encodeURIComponent(central)}/camas`, this.cabeceras());
  }

  /** Abrir el detalle queda registrado en la bitácora de consultas. */
  detalle(espacio: string): Observable<DetalleCama> {
    return this.http.get<DetalleCama>(`${this.base}/camas/${encodeURIComponent(espacio)}`, this.cabeceras());
  }

  marcarVisto(espacio: string): Observable<void> {
    return this.http.post<void>(`${this.base}/camas/${encodeURIComponent(espacio)}/visto`, {}, this.cabeceras());
  }

  novedades(central?: string): Observable<EventoHospitalizacion[]> {
    const params: Record<string, string> = central ? { central } : {};
    return this.http.get<EventoHospitalizacion[]>(`${this.base}/novedades`, { ...this.cabeceras(), params });
  }

  carrito(central: string): Observable<Carrito> {
    return this.http.get<Carrito>(`${API_BASE_URL}/farmacia/carrito`, { ...this.cabeceras(), params: { central } });
  }

  /** Saca del carrito lo que se metió (por ejemplo, porque se canceló): regresa al inventario. */
  quitar(idIngreso: number, clave: string, motivo?: string): Observable<Carrito> {
    return this.http.post<Carrito>(`${API_BASE_URL}/farmacia/carrito/quitar`, { idIngreso, clave, motivo }, this.cabeceras());
  }

  /** Termina el carrito (del día o de urgencia): regresa la baja por volumen para capturar en Intelisis. */
  terminar(central: string, confirmarCancelados = false): Observable<HojaBaja[]> {
    return this.http.post<HojaBaja[]>(`${API_BASE_URL}/farmacia/carrito/terminar`, {}, {
      ...this.cabeceras(),
      params: { central, confirmarCancelados },
    });
  }

  /** Hoja de alta (devolución de stock), mismo formato que la hoja de baja. */
  hojaAlta(folio: number): Observable<HojaBaja[]> {
    return this.http.get<HojaBaja[]>(`${API_BASE_URL}/farmacia/altas/${folio}/hoja`, this.cabeceras());
  }

  /** Hojas de baja de un vale de quirófano: una por paciente, solo con lo que se usó. */
  hojasBajaValeQuirofano(valeId: string): Observable<HojaBaja[]> {
    return this.http.get<HojaBaja[]>(`${API_BASE_URL}/farmacia/quirofano/vales/${encodeURIComponent(valeId)}/hojas-baja`, this.cabeceras());
  }

  /** Hoja de baja de una entrega de Ventanilla (folio "E" + número de entrega). */
  /** Hoja de una baja por stock de un área (ej. soluciones): las bajas que se registraron juntas. */
  hojaBajaStock(bajas: string): Observable<HojaBaja[]> {
    return this.http.get<HojaBaja[]>(`${API_BASE_URL}/farmacia/bajas/hoja-baja`, { ...this.cabeceras(), params: { ids: bajas } });
  }

  hojaBajaEntrega(entregas: string): Observable<HojaBaja[]> {
    return this.http.get<HojaBaja[]>(`${API_BASE_URL}/farmacia/entregas/hoja-baja`, { ...this.cabeceras(), params: { ids: entregas } });
  }

  hojasBaja(central: string, dia?: string, ingreso?: number, cierre?: string): Observable<HojaBaja[]> {
    const params: Record<string, string> = { central };
    if (cierre) params['cierre'] = cierre;
    if (dia) params['dia'] = dia;
    if (ingreso) params['ingreso'] = String(ingreso);
    return this.http.get<HojaBaja[]>(`${API_BASE_URL}/farmacia/carrito/hojas-baja`, { ...this.cabeceras(), params });
  }

  /** Bajas por volumen del área en el día (una por carrito terminado), o la de un folio. */
  bajasVolumen(central: string, dia?: string, folio?: number): Observable<HojaBaja[]> {
    const params: Record<string, string> = { central };
    if (dia) params['dia'] = dia;
    if (folio) params['folio'] = String(folio);
    return this.http.get<HojaBaja[]>(`${API_BASE_URL}/farmacia/carrito/bajas-volumen`, { ...this.cabeceras(), params });
  }

  indicaciones(central: string, ingresos?: number[], dia?: string, desdeIngreso = false): Observable<HojaIndicaciones[]> {
    const params: Record<string, string> = { central };
    if (desdeIngreso) params['desdeIngreso'] = 'true';
    if (ingresos?.length) params['ingresos'] = ingresos.join(',');
    if (dia) params['dia'] = dia;
    return this.http.get<HojaIndicaciones[]>(`${API_BASE_URL}/farmacia/carrito/indicaciones`, { ...this.cabeceras(), params });
  }

  /** Reconoce la caja por su código de barras y dice a qué pacientes del área les toca. */
  /** Con `clave`, un código que SICOMED no conocía queda ligado a ese medicamento (HU42). */
  escanear(central: string, codigo: string, lote?: string, clave?: string): Observable<EscaneoCarrito> {
    return this.http.post<EscaneoCarrito>(`${API_BASE_URL}/farmacia/carrito/escanear`, { central, codigo, lote, clave }, this.cabeceras());
  }

  /** Entrega al paciente: descuenta el inventario de Farmacia (lote GS1 o FEFO). */
  // aditivoDe: clave de la solución para la que se surte como aditivo (ej. potasio para la Hartmann).
  surtir(idIngreso: number, clave: string, piezas: number, lote?: string, desdeHistorial = false, aditivoDe?: string | null): Observable<SurtidoCarrito> {
    return this.http.post<SurtidoCarrito>(`${API_BASE_URL}/farmacia/carrito/surtir`, { idIngreso, clave, piezas, lote, desdeHistorial, aditivoDe }, this.cabeceras());
  }

  /** Surtido de un día anterior que no se capturó (aunque después se cancelara): queda con esa fecha y su propia hoja. */
  /** cierre: el del surtido anterior de la misma sesión con esa fecha, para que todo salga en una sola hoja por paciente. */
  surtirDiaAnterior(idIngreso: number, dia: string, clave: string, piezas: number, lote?: string, cierre?: string, aditivoDe?: string | null): Observable<SurtidoDiaAnterior> {
    return this.http.post<SurtidoDiaAnterior>(`${API_BASE_URL}/farmacia/carrito/surtir-dia-anterior`, { idIngreso, dia, clave, piezas, lote, cierre, aditivoDe }, this.cabeceras());
  }

  /** Carrito abierto: lo ya metido de esa clave se surtió otro día; sale de hoy y queda en ese día (mismos lotes, su hoja). */
  pasarADiaAnterior(idIngreso: number, claves: string[], dia: string): Observable<SurtidoDiaAnterior> {
    return this.http.post<SurtidoDiaAnterior>(`${API_BASE_URL}/farmacia/carrito/pasar-a-dia-anterior`, { idIngreso, claves, dia }, this.cabeceras());
  }

  /** Historial de la cama (7 días): lo surtido y lo que quedó sin surtir (se puede surtir hoy). */
  historial(idIngreso: number): Observable<HistorialCama> {
    return this.http.get<HistorialCama>(`${API_BASE_URL}/farmacia/carrito/historial`, { ...this.cabeceras(), params: { idIngreso } });
  }

  estado(): Observable<EstadoHospitalizacion> {
    return this.http.get<EstadoHospitalizacion>(`${this.base}/estado`, this.cabeceras());
  }
}
