package com.kitlisto.catalog.importing;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Lector CSV minimo (RFC 4180) sin dependencias: comillas dobles con {@code ""} como escape, saltos de linea dentro
 * de celdas entre comillas (se normalizan a LF), fin de linea CRLF o LF y BOM UTF-8. El separador ({@code ,} o
 * {@code ;}) se detecta en la primera linea: Excel en espanol exporta con punto y coma.
 *
 * <p>Nunca incluye el contenido de las celdas en mensajes de error ni logs: solo el numero de linea.
 */
public final class CsvParser {

    /** Registro con la linea fisica (base 1) donde empieza: coincide con la fila de la planilla. */
    public record Row(int line, List<String> cells) {

        public boolean isBlank() {
            return cells.stream().allMatch(String::isBlank);
        }

        @Override
        public String toString() {
            return "CsvParser.Row[line=" + line + ", cells=" + cells.size() + "]";
        }
    }

    public record Result(char delimiter, List<Row> rows) {
    }

    /** CSV mal formado (comilla sin cerrar o texto despues de una comilla de cierre). */
    public static final class MalformedCsvException extends Exception {

        private final int line;

        MalformedCsvException(int line) {
            super("CSV mal formado", null, false, false);
            this.line = line;
        }

        public int line() {
            return line;
        }
    }

    private CsvParser() {
    }

    /** Decodifica UTF-8 estricto (sin reemplazos silenciosos); vacio si los bytes no son UTF-8 valido. */
    public static Optional<String> decodeUtf8(byte[] bytes) {
        try {
            return Optional.of(StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString());
        } catch (CharacterCodingException notUtf8) {
            return Optional.empty();
        }
    }

    public static Result parse(String text) throws MalformedCsvException {
        String content = text.startsWith("﻿") ? text.substring(1) : text;
        char delimiter = detectDelimiter(content);
        List<Row> rows = new ArrayList<>();
        List<String> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        int line = 1;
        int rowStart = 1;
        boolean quoted = false;
        boolean afterClosingQuote = false;
        boolean cellStarted = false;
        int i = 0;
        int n = content.length();
        while (i < n) {
            char c = content.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < n && content.charAt(i + 1) == '"') {
                        cell.append('"');
                        i += 2;
                    } else {
                        quoted = false;
                        afterClosingQuote = true;
                        i++;
                    }
                    continue;
                }
                if (c == '\r' || c == '\n') {
                    if (c == '\r' && i + 1 < n && content.charAt(i + 1) == '\n') {
                        i++;
                    }
                    line++;
                    cell.append('\n');
                } else {
                    cell.append(c);
                }
                i++;
                continue;
            }
            if (c == delimiter) {
                cells.add(cell.toString());
                cell.setLength(0);
                afterClosingQuote = false;
                cellStarted = false;
                i++;
                continue;
            }
            if (c == '\r' || c == '\n') {
                if (c == '\r' && i + 1 < n && content.charAt(i + 1) == '\n') {
                    i++;
                }
                cells.add(cell.toString());
                rows.add(new Row(rowStart, List.copyOf(cells)));
                cells.clear();
                cell.setLength(0);
                afterClosingQuote = false;
                cellStarted = false;
                i++;
                line++;
                rowStart = line;
                continue;
            }
            if (afterClosingQuote) {
                throw new MalformedCsvException(line);
            }
            if (c == '"' && !cellStarted) {
                quoted = true;
            } else {
                cell.append(c);
            }
            cellStarted = true;
            i++;
        }
        if (quoted) {
            throw new MalformedCsvException(rowStart);
        }
        if (cellStarted || !cells.isEmpty()) {
            cells.add(cell.toString());
            rows.add(new Row(rowStart, List.copyOf(cells)));
        }
        return new Result(delimiter, rows);
    }

    /** Punto y coma si en la primera linea (fuera de comillas) hay mas {@code ;} que {@code ,}; si no, coma. */
    static char detectDelimiter(String content) {
        int commas = 0;
        int semicolons = 0;
        boolean quoted = false;
        for (int i = 0; i < content.length(); i++) {
            char c = content.charAt(i);
            if (c == '"') {
                quoted = !quoted;
            } else if (!quoted && (c == '\r' || c == '\n')) {
                break;
            } else if (!quoted && c == ',') {
                commas++;
            } else if (!quoted && c == ';') {
                semicolons++;
            }
        }
        return semicolons > commas ? ';' : ',';
    }
}
