// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.phoenix;

import app.reseam.discord.phoenix.WireValue;
import app.reseam.discord.phoenix.WireWriter;
import app.reseam.discord.phoenix.ui.ViewOp;
import app.reseam.discord.phoenix.ui.ViewOpsKt;
import java.io.ByteArrayOutputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Views Discord creates, encoded as the batch Phoenix renders. Props are keyed by their index in
 * FakeDiscord.VIEW_PROPS. It is Java because the runtime keeps its view codec internal to Kotlin.
 */
public final class ViewBatch {
    private final WireWriter ops = new WireWriter();

    public ViewBatch create(int node, String kind, Map<Integer, ? extends WireValue> props) {
        ViewOpsKt.op(ops, new ViewOp.Create(node, kind, props));
        return this;
    }

    public ViewBatch children(int parent, List<Integer> children) {
        ViewOpsKt.op(ops, new ViewOp.Children(parent, children));
        return this;
    }

    public byte[] bytes() {
        byte[] header = ViewOpsKt.emptyViewBatch();
        byte[] body = ops.bytes();
        ByteArrayOutputStream batch = new ByteArrayOutputStream();
        batch.write(header, 0, header.length);
        batch.write(body, 0, body.length);
        return batch.toByteArray();
    }

    /** The props each view ends up with in a batch Phoenix rendered, by node. */
    public static Map<Integer, Map<Integer, WireValue>> props(byte[] rendered) {
        Map<Integer, Map<Integer, WireValue>> views = new HashMap<>();
        for (ViewOp op : ViewOpsKt.viewOps(rendered, rendered.length)) {
            if (op instanceof ViewOp.Create) {
                ViewOp.Create create = (ViewOp.Create) op;
                views.computeIfAbsent(create.getNode(), node -> new HashMap<>()).putAll(create.getProps());
            } else if (op instanceof ViewOp.Update) {
                ViewOp.Update update = (ViewOp.Update) op;
                views.computeIfAbsent(update.getNode(), node -> new HashMap<>()).putAll(update.getProps());
            }
        }
        return views;
    }
}
