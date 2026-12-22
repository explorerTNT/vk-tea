package com.vktea.search;

import static org.junit.Assert.*;
import android.content.Context;
import com.vktea.api.VKApi;
import com.vktea.auth.Session;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import java.util.ArrayList;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, shadows = LocationDirectoryTest.Api.class)
public class LocationDirectoryTest {
    private Context context;
    private LocationDirectory directory;
    private Result result;
    @Before public void setup() {
        context = RuntimeEnvironment.getApplication();
        Session.save(context, "synthetic-token", "1");
        Api.calls.clear(); directory = new LocationDirectory(); result = new Result();
    }
    @Test public void countriesSearchUsesFullSnapshotWithoutUnsupportedQueryParameter() throws Exception {
        directory.countries(context, "Фран", 0, result);
        assertFalse(Api.calls.get(0).params.contains("q="));
        Api.calls.get(0).callback.success(new JSONObject("{response:{count:2,items:[{id:1,title:'Россия'}]}}"));
        assertTrue(Api.calls.get(1).params.contains("offset=1"));
        Api.calls.get(1).callback.success(new JSONObject("{response:{count:2,items:[{id:2,title:'Франция'}]}}"));
        assertEquals(1, result.page.items.size());
        assertEquals(2, result.page.items.get(0).id);
        assertFalse(result.page.hasMore);
    }
    @Test public void citiesEncodeQueryAndUseRawRowOffset() throws Exception {
        directory.cities(context, 1, "Ростов & окрестности", 0, result);
        assertTrue(Api.calls.get(0).params.contains("country_id=1"));
        assertTrue(Api.calls.get(0).params.contains("%26"));
        Api.calls.get(0).callback.success(new JSONObject("{response:{count:3,items:[{id:8,title:'Ростов',region:'Область'},{id:99999999999,title:'bad'}]}}"));
        assertEquals(1, result.page.items.size());
        assertEquals("Область", result.page.items.get(0).detail);
        assertEquals(2, result.page.nextOffset);
        assertTrue(result.page.hasMore);
    }
    @Test public void staleAndChangedSessionCallbacksAreIgnored() throws Exception {
        directory.cities(context, 1, "old", 0, result);
        directory.cancel();
        Api.calls.get(0).callback.success(new JSONObject("{response:{count:0,items:[]}}"));
        assertNull(result.page);
        directory.cities(context, 1, "new", 0, result);
        Session.save(context, "other-synthetic-token", "2");
        Api.calls.get(1).callback.success(new JSONObject("{response:{count:0,items:[]}}"));
        assertNull(result.page);
    }
    @Test public void invalidResponseIsAnErrorRatherThanEmptyResults() throws Exception {
        directory.countries(context, "", 0, result);
        Api.calls.get(0).callback.success(new JSONObject("{response:{count:1,items:[]}}"));
        assertTrue(result.error);
    }
    private static class Result implements LocationDirectory.Callback {
        LocationDirectory.Page page; boolean error;
        @Override public void success(LocationDirectory.Page page) { this.page = page; }
        @Override public void error() { error = true; }
    }
    @Implements(value = VKApi.class, isInAndroidSdk = false)
    public static class Api {
        static final List<Call> calls = new ArrayList<>();
        @Implementation protected static void get(Context context, String method, String params, VKApi.Callback callback) {
            calls.add(new Call(params, callback));
        }
    }
    private static class Call {
        final String params; final VKApi.Callback callback;
        Call(String params, VKApi.Callback callback) { this.params = params; this.callback = callback; }
    }
}
