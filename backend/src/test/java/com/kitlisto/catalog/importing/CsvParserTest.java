package com.kitlisto.catalog.importing;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CsvParserTest {

    private static List<List<String>> cells(CsvParser.Result result) {
        return result.rows().stream().map(CsvParser.Row::cells).toList();
    }

    @Test
    void parsesCommaSeparatedWithCrlfAndTrailingNewline() throws Exception {
        CsvParser.Result result = CsvParser.parse("sku,nombre\r\nA-1,Cuaderno\r\nB-2,Lápiz\r\n");
        assertThat(result.delimiter()).isEqualTo(',');
        assertThat(cells(result)).containsExactly(List.of("sku", "nombre"), List.of("A-1", "Cuaderno"),
                List.of("B-2", "Lápiz"));
        assertThat(result.rows()).extracting(CsvParser.Row::line).containsExactly(1, 2, 3);
    }

    @Test
    void detectsSemicolonFromHeaderAndKeepsCommasInsideCells() throws Exception {
        CsvParser.Result result = CsvParser.parse("sku;nombre;precio\nA-1;Cuaderno, rayado;1234,50");
        assertThat(result.delimiter()).isEqualTo(';');
        assertThat(cells(result).get(1)).containsExactly("A-1", "Cuaderno, rayado", "1234,50");
    }

    @Test
    void handlesQuotesEscapedQuotesAndMultilineCells() throws Exception {
        CsvParser.Result result = CsvParser.parse("a,b,c\n\"x, y\",\"dijo \"\"hola\"\"\",\"línea 1\r\nlínea 2\"\nz,,\"\"\n");
        assertThat(cells(result).get(1)).containsExactly("x, y", "dijo \"hola\"", "línea 1\nlínea 2");
        assertThat(cells(result).get(2)).containsExactly("z", "", "");
        assertThat(result.rows().get(2).line()).as("cuenta la linea fisica").isEqualTo(4);
    }

    @Test
    void stripsBomAndKeepsEmptyTrailingCell() throws Exception {
        CsvParser.Result result = CsvParser.parse("﻿sku,nombre\nA,");
        assertThat(cells(result)).containsExactly(List.of("sku", "nombre"), List.of("A", ""));
    }

    @Test
    void blankRowsAreReportedAsBlank() throws Exception {
        CsvParser.Result result = CsvParser.parse("a;b\n;;\n\nx;y\n");
        assertThat(result.rows()).extracting(CsvParser.Row::isBlank).containsExactly(false, true, true, false);
    }

    @Test
    void rejectsUnclosedQuoteAndTextAfterClosingQuote() {
        assertThatThrownBy(() -> CsvParser.parse("a,b\n1,\"abierta\n2,3\n"))
                .isInstanceOf(CsvParser.MalformedCsvException.class)
                .satisfies(e -> assertThat(((CsvParser.MalformedCsvException) e).line()).isEqualTo(2))
                .hasMessage("CSV mal formado");
        assertThatThrownBy(() -> CsvParser.parse("a,b\n\"x\"y,2\n")).isInstanceOf(CsvParser.MalformedCsvException.class);
    }

    @Test
    void decodesOnlyValidUtf8() {
        assertThat(CsvParser.decodeUtf8("Geometría".getBytes(StandardCharsets.UTF_8))).contains("Geometría");
        assertThat(CsvParser.decodeUtf8("Geometría".getBytes(StandardCharsets.ISO_8859_1))).isEmpty();
    }
}
