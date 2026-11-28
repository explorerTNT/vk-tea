package com.vktea.friends;

import static org.junit.Assert.*;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class FriendRequestsRepositoryTest {
    @Test public void joinsProfilesAndConsumesRawSlotsIncludingDuplicatesAndOmittedProfiles() throws Exception {
        JSONObject root = new JSONObject("{response:{count:4,items:[{user_id:2},{user_id:1},{user_id:2},{user_id:3}],"
                + "profiles:[{id:1,first_name:'One'},{id:2,first_name:'Two'},{id:3,deactivated:'deleted'}]}}");
        FriendRequestsRepository.Page page = VkFriendRequestsRepository.parse(root, 0);
        assertEquals(4, page.total); assertEquals(4, page.consumed); assertEquals(2, page.items.size());
        assertEquals(2, page.items.get(0).id); assertEquals(1, page.items.get(1).id);
    }
    @Test public void rejectsMalformedOrNonAdvancingPages() throws Exception {
        assertMalformed("{response:{count:2,items:[]}}", 0);
        assertMalformed("{response:{count:1,items:[{user_id:2}]}}", 0);
        assertMalformed("{response:{count:1,items:[{}],profiles:[]}}", 0);
        FriendRequestsRepository.Page empty = VkFriendRequestsRepository.parse(new JSONObject("{response:{count:0,items:[]}}"), 0);
        assertTrue(empty.items.isEmpty());
    }
    private static void assertMalformed(String json, int offset) throws Exception {
        try { VkFriendRequestsRepository.parse(new JSONObject(json), offset); fail("Malformed page accepted"); }
        catch (JSONException expected) { }
    }
}
