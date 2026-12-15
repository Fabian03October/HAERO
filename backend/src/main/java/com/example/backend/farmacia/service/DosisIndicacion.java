package com.example.backend.farmacia.service;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Piezas al día según la indicación que escribe el médico en Intelisis ("TOMAR 1 TABLETA CADA 24 HORAS").
 * Los campos Dosis/Cada/Durante de vsa_RecetaD vienen vacíos o en cero (revisado el 11/dic/2026), así que se lee el texto.
 * Sirve para avisar cuando la receta pide más de lo que alcanza para 2 meses. null = no se entiende la indicación.
 * shortcut: reglas para lo que más se escribe; si una indicación común no se entiende, agregar su forma aquí.
 */
public final class DosisIndicacion {

    public static final int DIAS_MAXIMOS = 60;

    private static final String UNIDAD = "(?:tabletas?|tabs?|capsulas?|caps?|comprimidos?|grageas?|sobres?|piezas?|pzas?|parches?|ovulos?|supositorios?)";
    private static final Pattern CANTIDAD = Pattern.compile("(\\d+(?:[.,]\\d+)?|una|uno|un|media|medio|dos|tres|cuatro)\\s*(?:" + UNIDAD + ")?\\b");
    private static final Pattern CADA_HORAS = Pattern.compile("(?:cada|cda)\\s*(\\d+)\\s*(?:h\\b|hr|hrs|horas?)?");
    // Abreviado: "C-12HRS", "c 6 hrs" (aquí sí se exige que diga horas).
    private static final Pattern C_HORAS = Pattern.compile("\\bc\\s*[-./]?\\s*(\\d+)\\s*(?:h\\b|hr|hrs|horas)");
    private static final Pattern DURANTE = Pattern.compile("(?:por|x|durante)\\s*(\\d+)\\s*(dias?|semanas?|mes(?:es)?)");

    private DosisIndicacion() {
    }

    public static Double piezasPorDia(String indicacion) {
        if (indicacion == null || indicacion.isBlank()) return null;
        String t = Normalizer.normalize(indicacion, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", " ");
        Double cantidad = cantidad(t);
        Double tomasAlDia = tomasAlDia(t);
        if (tomasAlDia == null) return null;
        return (cantidad == null ? 1.0 : cantidad) * tomasAlDia;
    }

    /** Días que dura el tratamiento si la indicación lo dice ("por 5 días"); null si no lo dice. */
    public static Integer dias(String indicacion) {
        if (indicacion == null) return null;
        String t = Normalizer.normalize(indicacion, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
        Matcher m = DURANTE.matcher(t);
        if (!m.find()) return null;
        int n = Integer.parseInt(m.group(1));
        return m.group(2).startsWith("seman") ? n * 7 : m.group(2).startsWith("mes") ? n * 30 : n;
    }

    /**
     * Piezas que alcanzan para 2 meses (o para lo que dure el tratamiento, si es menos), redondeado a cajas completas.
     * null si no se entiende la indicación.
     */
    public static Integer piezasDosMeses(String indicacion, Integer piezasPorCaja) {
        Double alDia = piezasPorDia(indicacion);
        if (alDia == null || alDia <= 0) return null;
        Integer dias = dias(indicacion);
        double piezas = Math.ceil(alDia * Math.min(dias == null ? DIAS_MAXIMOS : dias, DIAS_MAXIMOS));
        if (piezasPorCaja == null || piezasPorCaja <= 1) return (int) piezas;
        return (int) Math.ceil(piezas / piezasPorCaja) * piezasPorCaja;
    }

    private static Double cantidad(String t) {
        // La cantidad es el número que va antes de la unidad o al inicio ("tomar 1 cada 8 horas"), no el de "cada 8".
        Matcher m = CANTIDAD.matcher(t.replaceAll("(?:cada|cda)\\s*\\d+", " ").replaceAll("\\bc\\s*[-./]?\\s*\\d+", " ").replaceAll("(?:por|x|durante)\\s*\\d+", " ")
                .replaceAll("\\d+\\s*(?:mg|g|ml|mcg|ui|%)", " "));
        if (!m.find()) return null;
        double mas = t.matches(".*\\by media\\b.*") ? 0.5 : 0;
        return mas + switch (m.group(1)) {
            case "una", "uno", "un" -> 1.0;
            case "media", "medio" -> 0.5;
            case "dos" -> 2.0;
            case "tres" -> 3.0;
            case "cuatro" -> 4.0;
            default -> Double.parseDouble(m.group(1).replace(',', '.'));
        };
    }

    private static Double tomasAlDia(String t) {
        for (Pattern p : new Pattern[]{CADA_HORAS, C_HORAS}) {
            Matcher m = p.matcher(t);
            if (m.find()) {
                int horas = Integer.parseInt(m.group(1));
                if (horas > 0 && horas <= 168) return 24.0 / horas;
            }
        }
        Matcher veces = Pattern.compile("(\\d+|dos|tres|cuatro) veces (?:al|por) dia").matcher(t);
        if (veces.find()) return switch (veces.group(1)) { case "dos" -> 2.0; case "tres" -> 3.0; case "cuatro" -> 4.0; default -> Double.parseDouble(veces.group(1)); };
        if (t.matches(".*(cada|los) (lunes|martes|miercoles|jueves|viernes|sabado|domingo)s?\\b.*")) {
            // Días de la semana que se nombran: "cada sábado y cada domingo" = 2 tomas por semana.
            long dias = java.util.stream.Stream.of("lunes", "martes", "miercoles", "jueves", "viernes", "sabado", "domingo").filter(t::contains).count();
            return Math.max(1, dias) / 7.0;
        }
        if (t.contains("por semana")) return 1.0 / 7;
        if (t.matches(".*(cada|una vez a la|1 vez a la) semana.*|.*semanal.*")) return 1.0 / 7;
        if (t.contains("cada tercer dia")) return 0.5;
        if (t.matches(".*(cada|por la|en la|en las|por las|al|del|de la|de las) (noche|noches|manana|mananas|desayuno|comida|cena|dia).*")
                || t.matches(".*(diari[ao]|al dia|por dia|cada dia|una vez al dia|1 vez al dia).*")) return 1.0;
        return null;
    }
}
