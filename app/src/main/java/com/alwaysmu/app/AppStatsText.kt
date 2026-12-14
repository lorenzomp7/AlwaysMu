package com.alwaysmu.app

/**
 * Statistiche dell'app in «Diagnostica» (Piano N° 9 e 22): riga del metodo ricordato (o
 * «Ricorda il metodo» spento) e, se ci sono, la riga «Ripresa diversa: N volte». La seconda
 * non dipende dalla memoria del metodo: compare anche con «Ricorda il metodo» spento.
 * Pura e testata.
 */
object AppStatsText {

    /** Riga delle riprese diverse, solo se ce n'è almeno una. */
    fun warningsLine(count: Int, format: (Int) -> String): String? =
        if (count > 0) format(count) else null

    /** Testo completo: riga del metodo, poi quella delle riprese diverse se c'è. */
    fun compose(methodLine: String, warningsLine: String?): String =
        listOfNotNull(methodLine, warningsLine).joinToString("\n")
}
