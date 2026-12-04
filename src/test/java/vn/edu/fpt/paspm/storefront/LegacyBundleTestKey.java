package vn.edu.fpt.paspm.storefront;

import org.springframework.context.ApplicationContext;

public final class LegacyBundleTestKey {
    private LegacyBundleTestKey() {}

    public static String encode(ApplicationContext context, int store, long campaign, long layout) {
        return context.getBean(BundleKeys.class).encode(new BundleKeys.BlockRef(store, campaign, layout, 1, 1));
    }
}
