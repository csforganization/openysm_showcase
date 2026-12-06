package org.openysm.showcase.publication;

import java.io.IOException;

import static org.openysm.showcase.publication.LookPackage.Problem.EXPRESSION;
import static org.openysm.showcase.publication.LookPackage.rejected;

/** Per-package source budget. The codec deliberately leaves grammar to the observer's MoLang parser. */
final class LookPackageExpression {
    static final int MAX_ITEM_BYTES = 256 * 1024;
    private static final int MAX_TOTAL_BYTES = 8 * 1024 * 1024;
    private static final int MAX_ITEMS = 65_536;

    private int items;
    private int bytes;

    void spend(int length) throws IOException {
        if (++items > MAX_ITEMS) throw rejected(EXPRESSION, "total source item count exceeded");
        bytes += length;
        if (bytes > MAX_TOTAL_BYTES) throw rejected(EXPRESSION, "total source byte limit exceeded");
    }
}
