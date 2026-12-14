package com.kitlisto.catalog.product;

import com.kitlisto.audit.AuditEvent;
import com.kitlisto.audit.AuditLog;
import com.kitlisto.audit.AuditOutcome;
import com.kitlisto.catalog.importing.CsvParser;
import com.kitlisto.catalog.importing.ImportReport;
import com.kitlisto.catalog.importing.ImportReport.Action;
import com.kitlisto.catalog.importing.ImportReport.RowError;
import com.kitlisto.catalog.importing.ImportReport.RowResult;
import com.kitlisto.shared.ConflictException;
import com.kitlisto.shared.ErrorCodes;
import com.kitlisto.shared.SupplyCategory;
import com.kitlisto.tenancy.TenantContext;
import com.kitlisto.tenancy.TenantContextHolder;
import com.kitlisto.tenancy.TenantTransactional;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Importacion CSV del catalogo: alta o actualizacion por SKU. {@link #preview} no escribe nada; {@link #apply}
 * vuelve a analizar el archivo en la misma transaccion (con los productos existentes bloqueados) y solo escribe si
 * no hay ningun error: todo o nada. No guarda estado entre la vista previa y la confirmacion.
 *
 * <p>Reglas: las celdas opcionales vacias (descripcion, categoria, marca) no modifican un producto existente; en un
 * alta, categoria vacia es OTROS. Un SKU repetido en el archivo o de un producto archivado es error. Los mensajes
 * nunca repiten el contenido de las celdas.
 */
@Service
@TenantTransactional
public class ProductImportService {

    public static final int MAX_ROWS = 2000;

    static final String COL_SKU = "sku";
    static final String COL_NAME = "nombre";
    static final String COL_DESCRIPTION = "descripcion";
    static final String COL_CATEGORY = "categoria";
    static final String COL_BRAND = "marca";
    static final String COL_PRICE = "precio";
    private static final List<String> COLUMNS = List.of(COL_SKU, COL_NAME, COL_DESCRIPTION, COL_CATEGORY, COL_BRAND,
            COL_PRICE);
    private static final List<String> REQUIRED_COLUMNS = List.of(COL_SKU, COL_NAME, COL_PRICE);
    private static final Map<String, String> FIELD_TO_COLUMN = Map.of("sku", COL_SKU, "name", COL_NAME,
            "description", COL_DESCRIPTION, "brand", COL_BRAND, "price", COL_PRICE);

    private static final java.util.regex.Pattern PRICE = java.util.regex.Pattern.compile("^\\d+(\\.\\d+)?$");

    private final ProductRepository products;
    private final AuditLog audit;
    private final Validator validator;

    ProductImportService(ProductRepository products, AuditLog audit, Validator validator) {
        this.products = products;
        this.audit = audit;
        this.validator = validator;
    }

    @TenantTransactional(readOnly = true)
    public ImportReport preview(byte[] csv) {
        return analyze(TenantContextHolder.require(), csv, false).report(false);
    }

    /** Aplica la importacion si no hay errores. Con errores devuelve el reporte sin escribir nada. */
    public ImportReport apply(byte[] csv) {
        TenantContext ctx = TenantContextHolder.require();
        Analysis analysis = analyze(ctx, csv, true);
        if (analysis.errorCount() > 0 || analysis.planned.isEmpty()) {
            return analysis.report(false);
        }
        int created = 0;
        int updated = 0;
        for (Planned row : analysis.planned) {
            if (row.action == Action.CREATE) {
                Product product;
                try {
                    product = products.insert(ctx.tenantId(), row.draft);
                } catch (DuplicateKeyException concurrent) {
                    throw new ConflictException(ErrorCodes.SKU_DUPLICATE,
                            "Otro cambio creó un producto con un SKU del archivo. Volvé a previsualizar.");
                }
                audit.record(AuditEvent.of("PRODUCT_CREATED", AuditOutcome.SUCCESS, ctx.tenantId(), ctx.userId(),
                        "product", product.id(), Map.of("sku", product.sku(), "category", product.category().name(),
                                "source", "CSV_IMPORT")));
                created++;
            } else if (row.action == Action.UPDATE) {
                Product current = row.existing;
                Product.Draft d = row.draft;
                products.update(ctx.tenantId(), current.id(), d.name(), d.description(), d.category(), d.brand(),
                        d.price());
                audit.record(AuditEvent.of("PRODUCT_UPDATED", AuditOutcome.SUCCESS, ctx.tenantId(), ctx.userId(),
                        "product", current.id(), Map.of("sku", current.sku(), "changed_fields", row.changedFields,
                                "source", "CSV_IMPORT")));
                updated++;
            }
        }
        int unchanged = analysis.planned.size() - created - updated;
        audit.record(AuditEvent.of("CATALOG_IMPORTED", AuditOutcome.SUCCESS, ctx.tenantId(), ctx.userId(),
                "product_import", null, Map.of("total_rows", analysis.totalRows, "created", created,
                        "updated", updated, "unchanged", unchanged)));
        return analysis.report(true);
    }

    // ---------------------------------------------------------------- analisis

    private static final class Planned {
        final int line;
        final Action action;
        final Product existing;
        final Product.Draft draft;
        final List<String> changedFields;

        Planned(int line, Action action, Product existing, Product.Draft draft, List<String> changedFields) {
            this.line = line;
            this.action = action;
            this.existing = existing;
            this.draft = draft;
            this.changedFields = changedFields;
        }
    }

    private static final class Analysis {
        int totalRows;
        final List<Planned> planned = new ArrayList<>();
        final List<RowError> errors = new ArrayList<>();

        int errorCount() {
            return errors.size();
        }

        void error(Integer line, String column, String code, String message) {
            errors.add(new RowError(line, column, code, message));
        }

        ImportReport report(boolean applied) {
            int create = (int) planned.stream().filter(p -> p.action == Action.CREATE).count();
            int update = (int) planned.stream().filter(p -> p.action == Action.UPDATE).count();
            int unchanged = (int) planned.stream().filter(p -> p.action == Action.UNCHANGED).count();
            List<RowResult> rows = planned.stream()
                    .map(p -> new RowResult(p.line, p.draft.sku(), p.action, p.changedFields)).toList();
            List<RowError> sorted = errors.stream()
                    .sorted(Comparator.comparing(RowError::line, Comparator.nullsFirst(Comparator.naturalOrder())))
                    .limit(ImportReport.MAX_LISTED_ERRORS).toList();
            return new ImportReport(totalRows, create, update, unchanged, applied, rows, sorted, errors.size());
        }
    }

    /** Fila leida y validada, antes de compararla con el catalogo. */
    private record Candidate(int line, ImportedProduct product, SupplyCategory category) {
    }

    private Analysis analyze(TenantContext ctx, byte[] csv, boolean lock) {
        Analysis analysis = new Analysis();
        Optional<String> text = CsvParser.decodeUtf8(csv);
        if (text.isEmpty()) {
            analysis.error(null, null, "INVALID_ENCODING",
                    "El archivo debe estar en UTF-8 (en Excel: Guardar como > CSV UTF-8).");
            return analysis;
        }
        CsvParser.Result parsed;
        try {
            parsed = CsvParser.parse(text.get());
        } catch (CsvParser.MalformedCsvException malformed) {
            analysis.error(malformed.line(), null, "MALFORMED_CSV",
                    "Formato CSV inválido: hay comillas sin cerrar o texto después de una comilla de cierre.");
            return analysis;
        }
        List<CsvParser.Row> rows = parsed.rows().stream().dropWhile(CsvParser.Row::isBlank).toList();
        if (rows.isEmpty()) {
            analysis.error(null, null, "EMPTY_FILE", "El archivo está vacío.");
            return analysis;
        }
        Map<String, Integer> header = header(rows.getFirst(), analysis);
        if (header == null) {
            return analysis;
        }
        List<CsvParser.Row> data = rows.subList(1, rows.size()).stream().filter(r -> !r.isBlank()).toList();
        analysis.totalRows = data.size();
        if (data.isEmpty()) {
            analysis.error(null, null, "EMPTY_FILE", "El archivo no tiene filas de productos.");
            return analysis;
        }
        if (data.size() > MAX_ROWS) {
            analysis.error(null, null, "TOO_MANY_ROWS",
                    "El archivo supera el máximo de " + MAX_ROWS + " productos por importación.");
            return analysis;
        }
        int width = rows.getFirst().cells().size();
        List<Candidate> candidates = new ArrayList<>();
        for (CsvParser.Row row : data) {
            Candidate candidate = read(row, header, width, analysis);
            if (candidate != null) {
                candidates.add(candidate);
            }
        }
        Map<String, List<Candidate>> bySku = new LinkedHashMap<>();
        candidates.forEach(c -> bySku.computeIfAbsent(c.product.sku(), k -> new ArrayList<>()).add(c));
        List<Candidate> unique = new ArrayList<>();
        bySku.values().forEach(group -> {
            if (group.size() > 1) {
                group.forEach(c -> analysis.error(c.line, COL_SKU, "DUPLICATE_SKU",
                        "El SKU aparece más de una vez en el archivo."));
            } else {
                unique.add(group.getFirst());
            }
        });
        Map<String, Product> existing = new HashMap<>();
        if (!unique.isEmpty()) {
            products.findBySkus(ctx.tenantId(), unique.stream().map(c -> c.product.sku()).toList(), lock)
                    .forEach(p -> existing.put(p.sku(), p));
        }
        for (Candidate c : unique) {
            plan(c, existing.get(c.product.sku()), analysis);
        }
        analysis.planned.sort(Comparator.comparingInt(p -> p.line));
        return analysis;
    }

    /** Columnas por nombre (sin distinguir mayusculas ni tildes); null si el encabezado no es valido. */
    private static Map<String, Integer> header(CsvParser.Row row, Analysis analysis) {
        Map<String, Integer> index = new HashMap<>();
        boolean valid = true;
        for (int i = 0; i < row.cells().size(); i++) {
            String name = normalize(row.cells().get(i));
            if (name.isEmpty()) {
                continue;
            }
            if (!COLUMNS.contains(name) || index.putIfAbsent(name, i) != null) {
                valid = false;
            }
        }
        if (!valid || !index.keySet().containsAll(REQUIRED_COLUMNS)) {
            analysis.error(row.line(), null, "INVALID_HEADER",
                    "El encabezado debe tener las columnas sku, nombre y precio, y opcionalmente descripcion, "
                            + "categoria y marca, sin repetir ni agregar otras.");
            return null;
        }
        return index;
    }

    private Candidate read(CsvParser.Row row, Map<String, Integer> header, int width, Analysis analysis) {
        List<String> cells = row.cells();
        boolean extraCellsHaveData = cells.size() > width && cells.subList(width, cells.size()).stream()
                .anyMatch(cell -> !cell.isBlank());
        if (extraCellsHaveData) {
            analysis.error(row.line(), null, "COLUMN_COUNT", "La fila tiene más columnas que el encabezado.");
            return null;
        }
        int errorsBefore = analysis.errorCount();
        String sku = cell(cells, header, COL_SKU);
        String name = cell(cells, header, COL_NAME);
        String description = emptyToNull(cell(cells, header, COL_DESCRIPTION));
        String brand = emptyToNull(cell(cells, header, COL_BRAND));
        String rawCategory = cell(cells, header, COL_CATEGORY);
        String rawPrice = cell(cells, header, COL_PRICE);

        SupplyCategory category = null;
        if (!rawCategory.isEmpty()) {
            category = parseCategory(rawCategory);
            if (category == null) {
                analysis.error(row.line(), COL_CATEGORY, "INVALID_CATEGORY",
                        "Categoría desconocida. Usá: Cuadernos, Papelería, Escritura, Arte, Geometría, Libros, "
                                + "Higiene u Otros.");
            }
        }
        BigDecimal price = null;
        boolean priceUnreadable = false;
        if (!rawPrice.isEmpty()) {
            price = parsePrice(rawPrice);
            if (price == null) {
                priceUnreadable = true;
                analysis.error(row.line(), COL_PRICE, "INVALID_PRICE", PRICE_MESSAGE);
            }
        }
        ImportedProduct product = new ImportedProduct(sku, name, description, brand, price);
        for (ConstraintViolation<ImportedProduct> violation : validator.validate(product)) {
            String field = violation.getPropertyPath().toString();
            if (priceUnreadable && field.equals("price")) {
                continue;
            }
            String constraint = violation.getConstraintDescriptor().getAnnotation().annotationType().getSimpleName();
            String[] codeAndMessage = describe(field, constraint);
            analysis.error(row.line(), FIELD_TO_COLUMN.getOrDefault(field, field), codeAndMessage[0], codeAndMessage[1]);
        }
        if (analysis.errorCount() > errorsBefore) {
            return null;
        }
        return new Candidate(row.line(), product, category);
    }

    private static final String PRICE_MESSAGE =
            "Precio inválido: usá un número sin separador de miles y con hasta 2 decimales (por ejemplo 1234,50).";

    private static String[] describe(String field, String constraint) {
        return switch (constraint) {
            case "NotBlank", "NotNull" -> new String[]{"REQUIRED", "Campo obligatorio."};
            case "Size" -> new String[]{"TOO_LONG", "Supera el largo máximo permitido."};
            case "Pattern" -> new String[]{"INVALID_SKU",
                    "El SKU debe empezar con letra o número y solo admite letras, números, punto, guion y guion bajo."};
            case "SafeText" -> new String[]{"INVALID_CHARACTERS", "Contiene caracteres no permitidos."};
            case "DecimalMin", "Digits" -> new String[]{"INVALID_PRICE", PRICE_MESSAGE};
            default -> new String[]{"INVALID", "Valor inválido."};
        };
    }

    private static void plan(Candidate c, Product current, Analysis analysis) {
        ImportedProduct row = c.product;
        BigDecimal price = row.price().setScale(2, RoundingMode.UNNECESSARY);
        if (current == null) {
            Product.Draft draft = new Product.Draft(row.sku(), row.name(), row.description(),
                    c.category == null ? SupplyCategory.OTROS : c.category, row.brand(), price);
            analysis.planned.add(new Planned(c.line, Action.CREATE, null, draft, List.of()));
            return;
        }
        if (Product.ARCHIVED.equals(current.status())) {
            analysis.error(c.line, COL_SKU, "PRODUCT_ARCHIVED",
                    "El producto está archivado: no se puede actualizar por importación.");
            return;
        }
        List<String> changed = new ArrayList<>();
        String name = current.name();
        if (!row.name().equals(current.name())) {
            name = row.name();
            changed.add("name");
        }
        String description = current.description();
        if (row.description() != null && !row.description().equals(current.description())) {
            description = row.description();
            changed.add("description");
        }
        SupplyCategory category = current.category();
        if (c.category != null && c.category != current.category()) {
            category = c.category;
            changed.add("category");
        }
        String brand = current.brand();
        if (row.brand() != null && !Objects.equals(row.brand(), current.brand())) {
            brand = row.brand();
            changed.add("brand");
        }
        BigDecimal newPrice = current.price();
        if (price.compareTo(current.price()) != 0) {
            newPrice = price;
            changed.add("price");
        }
        Product.Draft draft = new Product.Draft(current.sku(), name, description, category, brand, newPrice);
        analysis.planned.add(new Planned(c.line, changed.isEmpty() ? Action.UNCHANGED : Action.UPDATE, current, draft,
                List.copyOf(changed)));
    }

    // ---------------------------------------------------------------- conversiones

    private static String cell(List<String> cells, Map<String, Integer> header, String column) {
        Integer index = header.get(column);
        if (index == null || index >= cells.size()) {
            return "";
        }
        return cells.get(index).strip();
    }

    private static String emptyToNull(String text) {
        return text.isEmpty() ? null : text;
    }

    /** Minusculas sin tildes ni espacios alrededor ("Categoría " → "categoria"). */
    static String normalize(String text) {
        String stripped = Normalizer.normalize(text.strip(), Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return stripped.toLowerCase(Locale.ROOT);
    }

    /** Acepta el codigo (PAPELERIA) o el nombre visible (Papelería), sin distinguir mayusculas ni tildes. */
    static SupplyCategory parseCategory(String raw) {
        String normalized = normalize(raw).toUpperCase(Locale.ROOT);
        for (SupplyCategory category : SupplyCategory.values()) {
            if (category.name().equals(normalized)) {
                return category;
            }
        }
        return null;
    }

    /** "1234,50", "1234.5" o "$ 1234" → decimal; null si tiene separador de miles, signo u otro texto. */
    static BigDecimal parsePrice(String raw) {
        String text = raw.strip();
        if (text.startsWith("$")) {
            text = text.substring(1).strip();
        }
        if (text.contains(",") && text.contains(".")) {
            return null;
        }
        text = text.replace(',', '.');
        if (!PRICE.matcher(text).matches() || text.length() > 40) {
            return null;
        }
        return new BigDecimal(text);
    }
}
