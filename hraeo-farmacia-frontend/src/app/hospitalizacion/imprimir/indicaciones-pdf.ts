import { jsPDF } from 'jspdf';
import { HojaIndicaciones, MedicamentoHoja } from '../hospitalizacion-api';

// Hoja "Indicaciones médicas" en PDF (carta): el acomodo queda fijo, no se recorre como al imprimir HTML.
// Cada paciente empieza en hoja nueva; si no cabe, sigue en otra con su nombre arriba. Margen izquierdo de 1 in para perforar.
const ANCHO = 612;
const ALTO = 792;
const IZQ = 72;
const DER = 32;
const ARRIBA = 36;
const ABAJO = 44;
const UTIL = ANCHO - IZQ - DER;

export function pdfIndicaciones(hojas: HojaIndicaciones[], titulo: string, fechaLarga: (v: string) => string,
                                fechaCorta: (v: string | null) => string,
                                incluir: (h: HojaIndicaciones, tipo: 'h' | 'i', i: number) => boolean = () => true): jsPDF {
  const doc = new jsPDF({ unit: 'pt', format: 'letter' });
  hojas.forEach((h, n) => {
    if (n > 0) doc.addPage();
    const primera = doc.getNumberOfPages();
    let y = ARRIBA;

    const texto = (valor: string, x: number, ancho: number, negrita = false, tam = 9): number => {
      doc.setFont('helvetica', negrita ? 'bold' : 'normal').setFontSize(tam);
      const lineas = doc.splitTextToSize(valor, ancho) as string[];
      doc.text(lineas, x, y);
      return lineas.length * tam * 1.25;
    };
    // Salto de hoja si lo que sigue no cabe; la hoja nueva lleva el nombre del paciente.
    const cabe = (alto: number): void => {
      if (y + alto <= ALTO - ABAJO) return;
      doc.addPage();
      y = ARRIBA;
      y += texto(`${h.paciente ?? ''} · Exp. ${h.expediente ?? ''} · Cama ${h.cama} (continúa)`, IZQ, UTIL, true, 8) + 6;
    };
    const seccion = (nombre: string): void => {
      cabe(40);
      doc.setFillColor(217, 217, 217).rect(IZQ, y - 9, UTIL, 13, 'F');
      texto(nombre, IZQ + 4, UTIL, true, 9);
      y += 12;
    };

    doc.setFont('helvetica', 'bold').setFontSize(10);
    doc.text('HOSPITAL REGIONAL DE ALTA ESPECIALIDAD DE OAXACA', IZQ + UTIL / 2, y, { align: 'center' });
    doc.setFont('helvetica', 'normal').setFontSize(8).text('CLUES: OCSSA007483', IZQ + UTIL, y + 12, { align: 'right' });
    doc.setFont('helvetica', 'bold').setFontSize(10).text(titulo, IZQ + UTIL / 2, y + 13, { align: 'center' });
    y += 34;

    const mitad = UTIL / 2;
    const datos: [string, string][] = [
      [`Nombre: ${h.paciente ?? ''}`, `Sexo: ${h.sexo ?? ''}    Edad: ${h.edad ?? ''}`],
      [`Fecha de nacimiento: ${fechaCorta(h.fechaNacimiento)}    Expediente: ${h.expediente ?? ''}`, `Cama: ${h.cama}    Área: ${h.area}`],
      [`Fecha de impresión: ${fechaLarga(h.fechaImpresion)}`, ''],
    ];
    for (const [a, b] of datos) {
      const alto = Math.max(texto(a, IZQ, mitad - 8), b ? texto(b, IZQ + mitad, mitad) : 0);
      y += alto;
    }
    y += 4;

    seccion('Indicaciones generales');
    for (const g of h.indicacionesGenerales.length ? h.indicacionesGenerales : ['—']) {
      cabe(12);
      y += texto(g.toUpperCase(), IZQ, UTIL);
    }

    const medicamento = (m: MedicamentoHoja, infusion: boolean): void => {
      const nombre = `${infusion ? '+ ' : ''}${m.clave ?? ''} - ${m.descripcion ?? ''}`;
      const indicacion = m.indicacion + (m.nota ? `  Nota: ${m.nota}` : '');
      doc.setFontSize(9);
      const alto = (doc.splitTextToSize(nombre, UTIL - 140).length + doc.splitTextToSize(indicacion, UTIL - 140).length) * 11.25 + 22;
      cabe(alto);
      const inicio = y;
      y += texto(nombre, IZQ, UTIL - 140, true);
      y += texto(indicacion, IZQ, UTIL - 140);
      const derecha = [m.externo ? 'Externo' : '', m.folio ? `Folio: ${m.folio}` : ''].filter(Boolean);
      doc.setFont('helvetica', 'bold').setFontSize(9);
      derecha.forEach((d, i) => doc.text(d, IZQ + UTIL, inicio + i * 11, { align: 'right' }));
      y = Math.max(y, inicio + derecha.length * 11) + 14;
      doc.setDrawColor(153).line(IZQ, y - 9, IZQ + UTIL, y - 9);
    };

    seccion('Medicamentos por Horario');
    const porHorario = h.medicamentosPorHorario.filter((_, i) => incluir(h, 'h', i));
    if (!porHorario.length) y += texto('Sin medicamentos por horario.', IZQ, UTIL);
    porHorario.forEach((m) => medicamento(m, false));
    const porInfusion = h.medicamentosPorInfusion.filter((_, i) => incluir(h, 'i', i));
    if (porInfusion.length) {
      seccion('Medicamentos por Infusión Continua');
      porInfusion.forEach((m) => medicamento(m, true));
    }

    seccion('Dieta');
    for (const [comida, valor] of [['DESAYUNO', h.desayuno], ['COMIDA', h.comida], ['CENA', h.cena]] as const) {
      cabe(12);
      y += texto(`${comida}  ${valor ?? ''}`, IZQ, UTIL);
    }

    // Firmas: nunca partidas entre dos hojas.
    cabe(90);
    y += 40;
    const firma = (x: number, medico: HojaIndicaciones['medicoTratante'], leyenda: string): void => {
      doc.setDrawColor(0).line(x, y, x + mitad - 30, y);
      doc.setFont('helvetica', 'normal').setFontSize(8);
      [medico?.nombre, medico?.cedula, medico?.especialidad, leyenda].filter((v): v is string => !!v)
        .forEach((v, i) => doc.text(i < 3 ? v.toUpperCase() : v, x + (mitad - 30) / 2, y + 11 + i * 10, { align: 'center' }));
    };
    firma(IZQ, h.medicoTratante, 'Firma del médico tratante');
    firma(IZQ + mitad + 15, h.medicoAdscrito, 'Firma del médico adscrito');

    // Pie en cada hoja del paciente: fecha, origen y "hoja x de n".
    const ultima = doc.getNumberOfPages();
    for (let p = primera; p <= ultima; p++) {
      doc.setPage(p);
      doc.setFont('helvetica', 'normal').setFontSize(8);
      doc.text(fechaLarga(h.fechaImpresion), IZQ, ALTO - 24);
      doc.text(`Impreso desde SICOMED · HRAEO · hoja ${p - primera + 1} de ${ultima - primera + 1}`, IZQ + UTIL, ALTO - 24, { align: 'right' });
    }
    doc.setPage(ultima);
  });
  return doc;
}
