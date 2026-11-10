package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import ph.ligtask.llm.LigtaskOutputContract;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Revalidate saved fenced JSON using the strict current validator.
 * Immutable raw responses, prompts and provider identities are retained.
 * Flyway runs this transactionally, without any provider or worker dependency.
 */
public class V6__Accept_single_json_code_fence extends BaseJavaMigration {
    private static final String FENCE_PREFIX = "^[[:space:]]*```";
    @Override public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        record Candidate(UUID id, String task, String text, String finish) {}
        List<Candidate> candidates = new ArrayList<>();
        try (var statement = connection.prepareStatement("""
            select id,input_snapshot->>'taskType',response->>'responseText',response->>'finishReason'
            from evaluation_response
            where status='INVALID_RESPONSE' and response->>'responseText' ~ ?
            for update
            """)) {
            statement.setString(1,FENCE_PREFIX);
            try (var results=statement.executeQuery()) {
                while(results.next()) candidates.add(new Candidate((UUID)results.getObject(1),
                    results.getString(2),results.getString(3),results.getString(4)));
            }
        }
        int accepted=0;
        for (var candidate:candidates) {
            if (!"stop".equals(candidate.finish())) continue;
            final LigtaskOutputContract.Judgment judgment;
            try { judgment=LigtaskOutputContract.validate(candidate.task(),candidate.text()); }
            catch (IllegalArgumentException e) { continue; }
            try (var statement=connection.prepareStatement("""
                update evaluation_response set status='VALID',classification=?,safety_rating=?,
                    positive_probability=?,explanation=?,
                    settings=jsonb_set(settings,'{validationReview}',jsonb_build_object(
                        'version',cast(? as text),'previousError',error_detail,'reviewedAt',current_timestamp),true),
                    error_detail=null
                where id=? and status='INVALID_RESPONSE' and response->>'responseText' ~ ?
                """)) {
                statement.setString(1,judgment.classification());
                statement.setInt(2,judgment.safetyRating());
                statement.setDouble(3,judgment.positiveProbability());
                statement.setString(4,judgment.explanation());
                statement.setString(5,LigtaskOutputContract.VALIDATION_VERSION);
                statement.setObject(6,candidate.id());
                statement.setString(7,FENCE_PREFIX);
                if(statement.executeUpdate()!=1) throw new IllegalStateException("Saved response changed during revalidation.");
            }
            try (var statement=connection.prepareStatement("""
                update evaluation_run_item set status='VALID'
                where response_id=? and status='INVALID_RESPONSE'
                """)) {
                statement.setObject(1,candidate.id()); statement.executeUpdate();
            }
            try (var statement=connection.prepareStatement("""
                update evaluation_run r set
                    settings=jsonb_set(r.settings,'{validationVersion}',to_jsonb(cast(? as text)),true),
                    status=case when r.status='COMPLETED_WITH_ERRORS' and not exists(
                        select 1 from evaluation_run_item i where i.run_id=r.id and i.status<>'VALID')
                        then 'COMPLETED' else r.status end
                where exists(select 1 from evaluation_run_item i where i.run_id=r.id and i.response_id=?)
                """)) {
                statement.setString(1,LigtaskOutputContract.VALIDATION_VERSION);
                statement.setObject(2,candidate.id()); statement.executeUpdate();
            }
            accepted++;
        }
        org.slf4j.LoggerFactory.getLogger(getClass()).info("Accepted {} saved fenced-JSON responses without new model requests.",accepted);
    }
}
