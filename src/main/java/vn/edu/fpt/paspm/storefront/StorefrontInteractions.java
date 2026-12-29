package vn.edu.fpt.paspm.storefront;

import java.util.Objects;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.fpt.paspm.common.ApiException;
import vn.edu.fpt.paspm.storefront.InteractionKeys.BlockType;
import vn.edu.fpt.paspm.storefront.InteractionKeys.Context;
import vn.edu.fpt.paspm.storefront.StorefrontInteractionController.InteractionRequest;
import vn.edu.fpt.paspm.storefront.StorefrontRepository.StoreRow;

@Service
class StorefrontInteractions {
    private final JdbcTemplate jdbc;
    private final StorefrontRepository repository;
    private final StorefrontService storefront;
    private final InteractionKeys keys;

    StorefrontInteractions(JdbcTemplate jdbc, StorefrontRepository repository, StorefrontService storefront,
            InteractionKeys keys) {
        this.jdbc = jdbc;
        this.repository = repository;
        this.storefront = storefront;
        this.keys = keys;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void record(String slug, InteractionRequest event) {
        Context context = keys.read(event.interactionKey());
        StoreRow store = repository.publicStoreForUpdate(slug);
        if (store == null || store.id() != context.storeId()) throw InteractionKeys.unavailable();
        var accepted = acceptedEvent(event.interactionId());
        if (accepted != null) {
            verifyReplay(accepted, context, event);
            return;
        }

        Integer position = validateCurrent(store, context, event);
        try {
            jdbc.update("""
                    INSERT INTO storefront_event(store_id,event_type,campaign_id,layout_id,layout_version,
                        block_no,interaction_id,block_type,product_id,placement_position)
                    VALUES (?,?,?,?,?,?,?,?,?,?)
                    """, store.id(), event.eventType(), context.campaignId(), context.layoutId(), context.layoutVersion(),
                    context.type().suggestion() ? null : context.blockNo(), event.interactionId(), context.type().name(), event.productId(), position);
        } catch (DuplicateKeyException duplicate) {
            // The unique interaction id also covers simultaneous writers locking different Stores.
            accepted = acceptedEvent(event.interactionId());
            if (accepted == null) throw duplicate;
            verifyReplay(accepted, context, event);
        }
    }

    private Integer validateCurrent(StoreRow store, Context context, InteractionRequest event) {
        var active = repository.activeLayout(store.id());
        if (active == null || active.campaignId() != context.campaignId() || active.layoutId() != context.layoutId()
                || active.layoutVersion() != context.layoutVersion() || !"READY".equals(active.status())
                || !repository.hasLayoutRevision(store.id(), active.layoutId(), active.layoutVersion())) {
            throw new ApiException(409, "Recommendation context is no longer active", "STOREFRONT_INTERACTION_STALE");
        }

        if (context.type().suggestion()) {
            if (!active.personalisation() || (context.type() == BlockType.BUY_AGAIN && !active.buyAgain())
                    || !Objects.equals(context.blockNo(), event.productId())) throw InteractionKeys.unavailable();
            return null;
        }
        var placement = storefront.activeHome(store, active, false).zones().stream().flatMap(zone -> zone.placements().stream())
                .filter(block -> block.type().equals(context.type().name()) && block.blockNo() == context.blockNo())
                .findFirst().orElseThrow(InteractionKeys::unavailable);
        Integer product = event.productId();
        if (placement.products().isEmpty() || (product != null
                && placement.products().stream().noneMatch(item -> item.productId() == product))) {
            throw InteractionKeys.unavailable();
        }
        if (product == null && context.type() != BlockType.BUNDLE) {
            throw new ApiException(400, "A Product is required for this recommendation action");
        }
        if ("ADD_TO_CART_CLICK".equals(event.eventType()) && context.type() == BlockType.BUNDLE && product == null && placement.bundleKey() == null) {
            throw new ApiException(400, "This recommendation action is unavailable");
        }
        if (product == null) return null;
        Integer position = repository.placementPosition(store.id(), active.layoutId(), placement.type(), placement.blockNo(), product);
        if (position == null) throw InteractionKeys.unavailable();
        return position;
    }

    private AcceptedEvent acceptedEvent(String interactionId) {
        return jdbc.query("""
                SELECT store_id,campaign_id,layout_id,layout_version,block_type,block_no,event_type,product_id
                FROM storefront_event WHERE interaction_id=?
                """, (rs, row) -> new AcceptedEvent(new Context(rs.getInt(1),rs.getLong(2),rs.getLong(3),rs.getLong(4),
                        BlockType.valueOf(rs.getString(5)),rs.getInt(6) == 0 ? rs.getInt(8) : rs.getInt(6)), rs.getString(7), rs.getObject(8, Integer.class)),
                interactionId).stream().findFirst().orElse(null);
    }

    private static void verifyReplay(AcceptedEvent accepted, Context context, InteractionRequest event) {
        if (accepted.context().storeId() != context.storeId()) throw InteractionKeys.unavailable();
        if (!accepted.context().equals(context) || !accepted.eventType().equals(event.eventType())
                || !Objects.equals(accepted.productId(), event.productId())) {
            throw new ApiException(409, "Interaction ID already belongs to a different event", "STOREFRONT_INTERACTION_CONFLICT");
        }
    }

    private record AcceptedEvent(Context context, String eventType, Integer productId) {}
}
