package vn.edu.fpt.paspm.utility;

import vn.edu.fpt.paspm.notification.Inbox;
import static vn.edu.fpt.paspm.notification.Notice.*;
import java.util.List;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.fpt.paspm.catalog.CatalogAccess;
import vn.edu.fpt.paspm.common.ApiException;
import vn.edu.fpt.paspm.utility.UtilityMatrixContracts.*;

@Service
public class UtilitySnapshotService {
    @org.springframework.beans.factory.annotation.Autowired private Inbox inbox;
    private final CatalogAccess access;
    private final UtilitySettingsRepository settings;
    private final UtilityMatrixBuilder builder;
    private final UtilitySnapshotRepository snapshots;
    private final UtilityFreezer freezer;
    public UtilitySnapshotService(CatalogAccess access,UtilitySettingsRepository settings,UtilityMatrixBuilder builder,UtilitySnapshotRepository snapshots,UtilityFreezer freezer) { this.access=access;this.settings=settings;this.builder=builder;this.snapshots=snapshots;this.freezer=freezer; }
    // Lock the policy before the Store config in every writer to serialize policy changes with snapshot capture.
    private UtilityVersionedContracts.FrozenV2 freeze(int store,RangeRequest range) { return freezer.freeze(store,range.asOfDate(),builder.sourceType()); }
    @Transactional(isolation=Isolation.REPEATABLE_READ)
    public MatrixPage preview(Jwt jwt,PreviewRequest request) {
        int page=request.page()==null?0:request.page(),size=request.pageSize()==null?20:request.pageSize();
        pagination(page,size);
        int store=access.currentStoreId(jwt);
        var frozen=freeze(store,request.range());
        var matrix=builder.build(store,request.range(),frozen);
        int start=(int)Math.min((long)page*size,matrix.items().size());
        return new MatrixPage(matrix.items().subList(start,Math.min(start+size,matrix.items().size())),page,size,matrix.items().size(),matrix.totalWeightedUtility(),matrix.sourceHash(),matrix.matrixHash(),matrix.warnings(),matrix.ready(),frozen);
    }
    @Transactional(isolation=Isolation.REPEATABLE_READ)
    public SnapshotView create(Jwt jwt,RangeRequest request) {
        int store=access.currentStoreId(jwt);
        int actor = Integer.parseInt(jwt.getSubject());
        try {
            return createSnapshot(store,actor,request);
        } catch (RuntimeException ex) {
            if (!(ex instanceof ApiException api) || api.status()>=500)
                events.publishEvent(new SnapshotFailure(store,actor,java.util.UUID.randomUUID().toString()));
            throw ex;
        }
    }

    @org.springframework.beans.factory.annotation.Autowired private org.springframework.context.ApplicationEventPublisher events;
    record SnapshotFailure(int store, int actor, String key) {}

    @org.springframework.transaction.event.TransactionalEventListener(phase=org.springframework.transaction.event.TransactionPhase.AFTER_ROLLBACK)
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public void failed(SnapshotFailure failure) {
        inbox.send(SNAPSHOT_FAILED,failure.store(),failure.actor(),null,failure.key(),"Không thể tạo Snapshot. Vui lòng thử lại.");
    }

    private SnapshotView createSnapshot(int store,int actor,RangeRequest request) {
        var frozen=freeze(store,request);
        var matrix=builder.build(store,request,frozen);
        if(matrix.items().isEmpty())throw new ApiException(400,"No eligible transaction items in the selected range");
        int id=snapshots.create(store,actor,request,frozen,matrix);
        snapshots.saveSeasons(id,store,frozen.seasons());
        snapshots.saveItems(id,matrix.items());
        inbox.send(SNAPSHOT_COMPLETED,store,actor,(long)id,String.valueOf(id),"Snapshot #" + id + " đã sẵn sàng.");
        return require(store,id);
    }
    @Transactional(readOnly=true) public SnapshotView get(Jwt jwt,int id) { return require(access.currentStoreId(jwt),id); }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public MatrixPage matrix(Jwt jwt,int id,int page,int size) {
        pagination(page,size);int store=access.currentStoreId(jwt);var snapshot=require(store,id);
        return new MatrixPage(snapshots.page(store,id,page,size),page,size,snapshots.countItems(store,id),snapshot.totalWeightedUtility(),snapshot.sourceHash(),snapshot.matrixHash(),snapshot.warnings(),true,snapshot.configuration());
    }
    private SnapshotView require(int store,int id) {
        var snapshot=snapshots.find(store,id);if(snapshot==null)throw new ApiException(404,"Utility snapshot not found");return snapshot;
    }
    private void pagination(int page,int size) { if(page<0||size<1||size>100)throw new ApiException(400,"Invalid pagination"); }
}
