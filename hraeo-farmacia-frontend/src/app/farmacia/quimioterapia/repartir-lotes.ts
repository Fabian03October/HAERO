interface Lote { lote: string; caducidad: string; piezas: number; caducoDespues?: boolean }

/** Cuántas piezas salen de cada lote: del elegido todo lo que alcance y lo demás de los que caducan antes. */
export function repartirPiezas(lotes: Lote[], piezas: number, elegido = ''): Map<string, number> {
  const orden = lotes.filter((l) => !l.caducoDespues || l.lote === elegido)
    .sort((a, b) => Number(b.lote === elegido) - Number(a.lote === elegido) || a.caducidad.localeCompare(b.caducidad));
  const reparto = new Map<string, number>();
  for (const l of orden) {
    const toma = Math.min(piezas, l.piezas);
    if (toma > 0) reparto.set(l.lote, toma);
    piezas -= toma;
  }
  return reparto;
}
