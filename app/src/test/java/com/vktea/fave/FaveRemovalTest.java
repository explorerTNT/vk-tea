package com.vktea.fave;

import static org.junit.Assert.*;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.HashMap;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class FaveRemovalTest {
    @Test public void usesOwnerRatherThanAuthorAndMapsEachSupportedType() throws Exception {
        JSONObject response = new JSONObject("{\"response\":{\"items\":["
                + "{\"type\":\"post\",\"post\":{\"owner_id\":-22,\"from_id\":19,\"id\":3}},"
                + "{\"type\":\"video\",\"video\":{\"owner_id\":12,\"id\":4}},"
                + "{\"type\":\"article\",\"article\":{\"owner_id\":-8,\"id\":5}},"
                + "{\"type\":\"user\",\"user\":{\"id\":42}},"
                + "{\"type\":\"group\",\"group\":{\"id\":33}},"
                + "{\"type\":\"link\",\"link\":{\"url\":\"https://x.example/a?x=1&y=2\"}},"
                + "{\"type\":\"photo\",\"photo\":{\"owner_id\":12,\"id\":5}},"
                + "{\"type\":\"post\",\"post\":{\"from_id\":19,\"id\":3}}]}} ");
        List<FaveModels.FaveEntry> list = FaveModels.parse(response, new HashMap<>());
        assertRemoval(list.get(0), "fave.removePost", "id=3&owner_id=-22");
        assertRemoval(list.get(1), "fave.removeVideo", "id=4&owner_id=12");
        assertRemoval(list.get(2), "fave.removeArticle", "article_id=5&owner_id=-8");
        assertRemoval(list.get(3), "fave.removePage", "user_id=42");
        assertRemoval(list.get(4), "fave.removePage", "group_id=33");
        assertRemoval(list.get(5), "fave.removeLink", "link=https%3A%2F%2Fx.example%2Fa%3Fx%3D1%26y%3D2");
        assertNull(FaveRemoval.forEntry(list.get(6)));
        assertNull(FaveRemoval.forEntry(list.get(7)));
    }

    private void assertRemoval(FaveModels.FaveEntry entry, String method, String params) {
        FaveRemoval action = FaveRemoval.forEntry(entry);
        assertNotNull(action);
        assertEquals(method, action.method);
        assertEquals(params, action.params);
    }
}
