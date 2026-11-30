// Abre en otra pestaña la hoja de baja de un surtido (se manda a imprimir sola). Hospitalización con carrito
// terminado usa su hoja por paciente; lo demás, la hoja de la entrega.
export function abrirHojaBaja(surtido: { id: number; central?: string | null; diaHoja?: string | null; ingreso?: number | null }): void {
  const params = surtido.central && surtido.diaHoja && surtido.ingreso
    ? new URLSearchParams({ central: surtido.central, dia: surtido.diaHoja, ingreso: String(surtido.ingreso) })
    : new URLSearchParams({ entrega: String(surtido.id) });
  window.open(`/farmacia/hospitalizacion/imprimir/bajas?${params}`, '_blank');
}

// "E-000123" → 123 (el folio de entrega que regresan Quimioterapia y Ventanilla).
export function idDeFolioEntrega(folio: string | null | undefined): number | null {
  const numero = folio?.match(/(\d+)$/)?.[1];
  return numero ? Number(numero) : null;
}
