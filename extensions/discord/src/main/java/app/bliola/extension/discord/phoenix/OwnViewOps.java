// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.phoenix;

import app.reseam.discord.phoenix.WireWriter;
import app.reseam.discord.phoenix.ui.ViewOp;
import app.reseam.discord.phoenix.ui.ViewOpsKt;
import java.util.Collections;
import java.util.List;

/** In Java because the runtime keeps its view codec internal to Kotlin. */
final class OwnViewOps {
    private OwnViewOps() {
    }

    static byte[] children(int parent, List<Integer> children) {
        WireWriter op = new WireWriter();
        ViewOpsKt.op(op, new ViewOp.Children(parent, children));
        return op.bytes();
    }

    /** A batch that changes nothing on {@code views}, for which phoenix-runtime runs the rules on them again. */
    static byte[] touch(List<Integer> views) {
        WireWriter batch = new WireWriter();
        batch.raw(ViewOpsKt.emptyViewBatch());
        for (int view : views) ViewOpsKt.op(batch, new ViewOp.Update(view, Collections.emptyMap()));
        return batch.bytes();
    }
}
