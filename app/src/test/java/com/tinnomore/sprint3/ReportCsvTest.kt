package com.tinnomore.sprint3

import org.junit.Assert.*
import org.junit.Test

class ReportCsvTest {
    @Test fun preservesAccentsCommasQuotesAndMultilineValues() {
        val parsed=ReportCsv.rows("\uFEFFnombre,nota\r\n\"Ana, Pérez\",\"Dijo \"\"hola\"\"\nsegunda línea\"\r\n")
        assertEquals(listOf("nombre","nota"),parsed[0])
        assertEquals(listOf("Ana, Pérez","Dijo \"hola\"\nsegunda línea"),parsed[1])
        assertEquals(2,parsed.size)
    }
    @Test fun preservesEmptyLastCellWithoutTrailingNewline() {
        assertEquals(listOf(listOf("a","b"),listOf("1","")),ReportCsv.rows("a,b\n1,"))
    }
    @Test(expected=IllegalArgumentException::class)
    fun rejectsAnIncompleteQuotedCell() { ReportCsv.rows("a\n\"incompleto") }
    @Test fun guardedFormulaRemainsLiteralText() {
        val guarded=ReportFiles.csvCell("=2+2")
        assertEquals("'=2+2",ReportCsv.rows(guarded).single().single())
    }
}
