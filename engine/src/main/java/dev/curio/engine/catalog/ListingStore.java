package dev.curio.engine.catalog;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Listings in the database, for browsing. */
@Repository
public class ListingStore {

    private static final String COLUMNS =
            "id, name, price, department, category, category_slug, subcategory, brand, condition";

    public record Category(String slug, String department, String name, long listings) {}

    public enum Sort {
        POPULAR("popularity DESC, id", "(popularity < :value OR (popularity = :value AND id > :id))", "popularity"),
        PRICE_LOW("price, id", "(price > :value OR (price = :value AND id > :id))", "price"),
        PRICE_HIGH("price DESC, id DESC", "(price < :value OR (price = :value AND id < :id))", "price");

        private final String order;
        private final String after;
        private final String column;

        Sort(String order, String after, String column) {
            this.order = order;
            this.after = after;
            this.column = column;
        }
    }

    /** Where a page starts: just after this listing. */
    public record Cursor(double value, long id) {}

    public record Page(List<Listing> listings, Cursor next) {}

    private record Row(Listing listing, double sortValue) {}

    private final JdbcClient jdbc;

    public ListingStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** One page, continuing from a listing rather than a page number, so deep pages stay fast. */
    public Page page(String categorySlug, Sort sort, Cursor after, int limit) {
        StringBuilder where = new StringBuilder("in_catalogue AND sold_at IS NULL");
        if (categorySlug != null) {
            where.append(" AND category_slug = :category");
        }
        if (after != null) {
            where.append(" AND ").append(sort.after);
        }
        JdbcClient.StatementSpec query = jdbc.sql("SELECT " + COLUMNS + ", " + sort.column + "::float8 AS sort_value"
                        + " FROM listing WHERE " + where + " ORDER BY " + sort.order + " LIMIT :limit")
                .param("limit", limit + 1);
        if (categorySlug != null) {
            query = query.param("category", categorySlug);
        }
        if (after != null) {
            query = query.param("value", after.value()).param("id", after.id());
        }
        List<Row> rows = query.query((row, n) -> new Row(read(row), row.getDouble("sort_value")))
                .list();
        boolean more = rows.size() > limit;
        List<Row> shown = more ? rows.subList(0, limit) : rows;
        Row last = more ? shown.get(shown.size() - 1) : null;
        return new Page(
                shown.stream().map(Row::listing).toList(),
                last == null
                        ? null
                        : new Cursor(last.sortValue(), last.listing().id()));
    }

    public List<Category> categories() {
        return jdbc.sql("""
                        SELECT category_slug, department, category, count(*) AS listings
                        FROM listing WHERE in_catalogue AND sold_at IS NULL
                        GROUP BY category_slug, department, category
                        ORDER BY listings DESC, category_slug
                        """)
                .query((row, n) -> new Category(
                        row.getString("category_slug"),
                        row.getString("department"),
                        row.getString("category"),
                        row.getLong("listings")))
                .list();
    }

    List<ListingDirectory.Entry> all() {
        return jdbc.sql("SELECT " + COLUMNS + ", popularity FROM listing WHERE in_catalogue")
                .query((row, n) -> new ListingDirectory.Entry(read(row), row.getFloat("popularity")))
                .list();
    }

    Set<Long> sold() {
        return new HashSet<>(jdbc.sql("SELECT id FROM listing WHERE sold_at IS NOT NULL")
                .query(Long.class)
                .list());
    }

    /** False when the listing doesn't exist. Selling twice keeps the first date. */
    boolean markSold(long id) {
        Optional<Long> found = jdbc.sql(
                        "UPDATE listing SET sold_at = coalesce(sold_at, now()) WHERE id = :id RETURNING id")
                .param("id", id)
                .query(Long.class)
                .optional();
        return found.isPresent();
    }

    private static Listing read(ResultSet row) throws SQLException {
        return new Listing(
                row.getLong("id"),
                row.getString("name"),
                row.getBigDecimal("price"),
                row.getString("department"),
                row.getString("category"),
                row.getString("category_slug"),
                row.getString("subcategory"),
                row.getString("brand"),
                row.getString("condition"));
    }
}
