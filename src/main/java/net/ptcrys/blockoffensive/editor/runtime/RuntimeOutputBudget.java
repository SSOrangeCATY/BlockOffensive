package net.ptcrys.blockoffensive.editor.runtime;

import net.ptcrys.fpsmatch.editor.common.codec.ExactJson;
import net.ptcrys.fpsmatch.editor.common.codec.JsonContractException;

import com.google.gson.JsonElement;

/** Per-document ExactJson limits plus the shared total; bytes are copied only by result accessors. */
final class RuntimeOutputBudget {

    private int remaining = ExactJson.MAX_UTF8_BYTES;

    ExactJson.FrozenJson freeze(JsonElement value) {
        final ExactJson.FrozenJson frozen;
        try {
            frozen = ExactJson.freeze(value);
        } catch (JsonContractException failure) {
            // Do not retain the source text, implementation message or exception cause.
            throw RuntimeMessages.invalid(failure.path());
        }
        return accept(frozen);
    }

    ExactJson.FrozenJson accept(ExactJson.FrozenJson value) {
        if (value.utf8Size() > remaining) throw RuntimeMessages.budget();
        remaining -= value.utf8Size();
        return value;
    }
}
