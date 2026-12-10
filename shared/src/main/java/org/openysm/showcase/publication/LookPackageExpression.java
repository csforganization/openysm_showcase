package org.openysm.showcase.publication;

import java.io.IOException;

import static org.openysm.showcase.publication.LookPackage.Problem.EXPRESSION;
import static org.openysm.showcase.publication.LookPackage.rejected;

/** Per-package source budget. The codec deliberately leaves grammar to the observer's MoLang parser. */
final class LookPackageExpression {
    static final int MAX_ITEM_BYTES = 256 * 1024;
    private static final int MAX_TOTAL_BYTES = 8 * 1024 * 1024;
    private int remaining = MAX_TOTAL_BYTES;

    void spend(int length) throws IOException {
        if (length > remaining) throw rejected(EXPRESSION, "total source byte limit exceeded");
        remaining -= length;
    }
}
