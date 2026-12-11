import { signal } from '@angular/core';

// Abre en otra pestaña la hoja de baja de un surtido (se manda a imprimir sola). Hospitalización con carrito
// terminado usa su hoja por paciente; lo demás, la hoja de la entrega.
export function abrirHojaBaja(surtido: { id: number; central?: string | null; diaHoja?: string | null; ingreso?: number | null; entregas?: number[];
                                         cierre?: string | null },
                              pestana?: Window | null): void {
  // Varias entregas (el carrito guarda una por medicamento) salen juntas en una hoja.
  const params = surtido.central && surtido.diaHoja && surtido.ingreso
    // Hospitalización: la hoja del paciente con su folio; con cierre, solo lo de ese despacho.
    ? new URLSearchParams({ central: surtido.central, dia: surtido.diaHoja, ingreso: String(surtido.ingreso), ...(surtido.cierre ? { cierre: surtido.cierre } : {}) })
    : new URLSearchParams({ entrega: (surtido.entregas?.length ? surtido.entregas : [surtido.id]).join(',') });
  abrirEn(`/farmacia/hospitalizacion/imprimir/bajas?${params}`, pestana);
}

// Chrome bloquea las pestañas que se abren después de esperar al servidor: se abre vacía al dar clic
// (pestanaParaImprimir) y aquí se le pone la hoja; sin pestaña, se abre una nueva.
export function pestanaParaImprimir(): Window | null {
  return window.open('', '_blank');
}

// La última hoja que se mandó abrir: si el navegador bloqueó la pestaña, la pantalla ofrece abrirla a mano.
export const ultimaHoja = signal<string | null>(null);

export function abrirEn(url: string, pestana?: Window | null): void {
  ultimaHoja.set(url);
  if (pestana && !pestana.closed) pestana.location.href = url;
  else window.open(url, '_blank');
}

// "E-000123" → 123 (el folio de entrega que regresan Quimioterapia y Ventanilla).
export function idDeFolioEntrega(folio: string | null | undefined): number | null {
  const numero = folio?.match(/(\d+)$/)?.[1];
  return numero ? Number(numero) : null;
}
