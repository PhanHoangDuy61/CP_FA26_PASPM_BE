package db.migration;

import java.sql.Connection;
import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/** Makes an F06 review note optional while retaining reviewer/time audit requirements. */
public final class V36__f06_optional_review_reason extends BaseJavaMigration {
    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        boolean mysql = connection.getMetaData().getDatabaseProductName().toLowerCase().contains("mysql");
        String dropConstraint = mysql
                ? "ALTER TABLE recommendation DROP CHECK ck_rec_review_fields"
                : "ALTER TABLE recommendation DROP CONSTRAINT ck_rec_review_fields";
        String alterHistoryReason = mysql
                ? "ALTER TABLE recommendation_review_history MODIFY COLUMN reason VARCHAR(1000) NULL"
                : "ALTER TABLE recommendation_review_history ALTER COLUMN reason VARCHAR(1000) NULL";
        String addConstraint = "ALTER TABLE recommendation ADD CONSTRAINT ck_rec_review_fields CHECK "
                + "((review_status='PENDING_REVIEW' AND reviewed_by IS NULL AND reviewed_at IS NULL AND review_reason IS NULL) "
                + "OR (review_status<>'PENDING_REVIEW' AND reviewed_by IS NOT NULL AND reviewed_at IS NOT NULL))";
        try (Statement statement = connection.createStatement()) {
            statement.execute(dropConstraint);
            statement.execute(alterHistoryReason);
            statement.execute(addConstraint);
        }
    }
}
