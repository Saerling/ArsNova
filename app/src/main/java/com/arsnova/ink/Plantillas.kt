package com.arsnova.ink

import kotlinx.serialization.Serializable

/**
 * Formatos de documento para lo que sale de «Convertir página»: el mismo contenido, organizado con las reglas de cada
 * estilo (preámbulo, portada, resumen, títulos). Todo compila tal cual en Overleaf.
 *  - Artículo: el arranque de un proyecto nuevo de Overleaf.
 *  - IEEE: clase IEEEtran (conferencia, dos columnas, autor con afiliación, resumen y palabras clave).
 *  - APA 7: clase apa7 en modo estudiante (portada con curso, profesor y fecha; títulos APA; referencias en APA).
 *  - Informe: portada con institución, curso y profesor; índice; capítulos.
 *  - Apuntes: sin portada, márgenes cómodos, para estudiar.
 */
object Plantillas {
    enum class Estilo(val nombre: String) { ARTICULO("Artículo (Overleaf)"), IEEE("IEEE"), APA("APA 7"), INFORME("Informe"), APUNTES("Apuntes") }

    @Serializable data class Datos(val titulo: String = "", val autor: String = "", val institucion: String = "", val curso: String = "",
        val profesor: String = "", val fecha: String = "", val resumen: String = "", val claves: String = "", val estilo: String = "ARTICULO")

    private fun hoy() = java.text.SimpleDateFormat("d 'de' MMMM 'de' yyyy", java.util.Locale("es")).format(java.util.Date())
    private fun mes() = java.text.SimpleDateFormat("MMMM yyyy", java.util.Locale("es")).format(java.util.Date()).replaceFirstChar { it.uppercase() }

    /** Lo de dentro del documento, sin preámbulo, portada ni resumen (para cambiar de estilo sin perder nada). */
    fun cuerpo(tex: String): String {
        var b = tex.substringAfter("\\begin{document}", tex).substringBefore("\\end{document}")
        b = b.replace(Regex("""\\(maketitle|tableofcontents|newpage|IEEEpeerreviewmaketitle)\b"""), "")
            .replace(Regex("""\\begin\{(abstract|IEEEkeywords)\}.*?\\end\{\1\}""", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("""\\(title|author|date|course|professor|affiliation|duedate|abstract|keywords|shorttitle)\{[^{}]*(\{[^{}]*\}[^{}]*)*\}"""), "")
        return b.trim()
    }

    /** Si el código ya trae un \title, se usa como título por defecto. */
    fun titulo(tex: String) = Regex("""\\title\{([^}]*)\}""").find(tex)?.groupValues?.get(1)

    /** El documento completo en el estilo elegido. [cuerpo] = secciones, párrafos, ecuaciones… */
    fun documento(e: Estilo, d: Datos, cuerpo: String): String {
        val t = d.titulo.ifBlank { "Sin título" }; val a = d.autor.ifBlank { "Autor" }; val f = d.fecha.ifBlank { mes() }
        val b = cuerpo.trim().ifBlank { "\\section{Introducción}\n" }
        val comunes = "\\usepackage[utf8]{inputenc}\n\\usepackage[T1]{fontenc}\n\\usepackage{amsmath, amssymb}\n\\usepackage{graphicx}\n\\usepackage{tikz}\n"
        return when (e) {
            Estilo.ARTICULO -> "\\documentclass{article}\n\\usepackage[spanish]{babel}\n$comunes\n\\title{$t}\n\\author{$a}\n\\date{$f}\n\n\\begin{document}\n\n\\maketitle\n\n" +
                (if (d.resumen.isNotBlank()) "\\begin{abstract}\n${d.resumen}\n\\end{abstract}\n\n" else "") + "$b\n\n\\end{document}\n"
            Estilo.IEEE -> "\\documentclass[conference]{IEEEtran}\n\\usepackage[spanish]{babel}\n$comunes\\usepackage{cite}\n\n\\begin{document}\n\n\\title{$t}\n\n" +
                "\\author{\\IEEEauthorblockN{$a}\n\\IEEEauthorblockA{${listOf(d.institucion, d.curso).filter { it.isNotBlank() }.joinToString(" \\\\ ").ifBlank { "Institución" }}}}\n\n\\maketitle\n\n" +
                "\\begin{abstract}\n${d.resumen.ifBlank { "Resumen del trabajo." }}\n\\end{abstract}\n\n\\begin{IEEEkeywords}\n${d.claves.ifBlank { "palabra clave, otra" }}\n\\end{IEEEkeywords}\n\n$b\n\n\\end{document}\n"
            Estilo.APA -> "\\documentclass[stu,12pt,a4paper,donotrepeattitle,floatsintext]{apa7}\n\\usepackage[spanish]{babel}\n$comunes\\usepackage[style=apa,backend=biber]{biblatex}\n\n" +
                "\\title{$t}\n\\shorttitle{${t.take(50)}}\n\\author{$a}\n\\affiliation{${d.institucion.ifBlank { "Institución" }}}\n\\course{${d.curso.ifBlank { "Curso" }}}\n" +
                "\\professor{${d.profesor.ifBlank { "Profesor(a)" }}}\n\\duedate{${d.fecha.ifBlank { hoy() }}}\n" + (if (d.resumen.isNotBlank()) "\\abstract{${d.resumen}}\n\\keywords{${d.claves}}\n" else "") +
                "\n\\begin{document}\n\n\\maketitle\n\n$b\n\n\\end{document}\n"
            Estilo.INFORME -> "\\documentclass[12pt,a4paper]{report}\n\\usepackage[spanish]{babel}\n$comunes\\usepackage[margin=2.5cm]{geometry}\n\n\\begin{document}\n\n" +
                "\\begin{titlepage}\n\\centering\n{\\large ${d.institucion.ifBlank { "Institución" }}\\par}\n\\vspace{2cm}\n{\\Huge\\bfseries $t\\par}\n\\vspace{1.5cm}\n{\\Large $a\\par}\n\\vfill\n" +
                "${d.curso.ifBlank { "Curso" }}\\par\n${d.profesor.ifBlank { "Profesor(a)" }}\\par\n${d.fecha.ifBlank { hoy() }}\\par\n\\end{titlepage}\n\n\\tableofcontents\n\\newpage\n\n" +
                b.replace("\\section{", "\\chapter{").replace("\\subsection{", "\\section{") + "\n\n\\end{document}\n"
            Estilo.APUNTES -> "\\documentclass[11pt]{article}\n\\usepackage[spanish]{babel}\n$comunes\\usepackage[margin=2cm]{geometry}\n\\setlength{\\parindent}{0pt}\n\\setlength{\\parskip}{6pt}\n\n" +
                "\\begin{document}\n\n{\\LARGE\\bfseries $t}\\\\[2pt]\n{\\small $f}\n\n$b\n\n\\end{document}\n"
        }
    }

    /** El arranque de un proyecto nuevo, como en Overleaf. */
    fun inicio(titulo: String) = documento(Estilo.ARTICULO, Datos(titulo = titulo), "\\section{Introducción}\n")
}
