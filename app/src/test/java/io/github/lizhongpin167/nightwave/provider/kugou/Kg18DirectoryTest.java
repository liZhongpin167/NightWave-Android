package io.github.lizhongpin167.nightwave.provider.kugou;

import com.musicone.source.kugou.Kg19Directory;
import com.musicone.source.kugou.DirectoryTransport;
import com.musicone.source.kugou.KugouCollectionClient;
import com.musicone.source.kugou.KugouManagedCollection;
import com.musicone.source.kugou.PlatformApiException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.function.IntFunction;
import kotlin.Unit;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class Kg18DirectoryTest {
    private static String log(String raw) {
        return Kg19Directory.INSTANCE.summary(200,raw.getBytes(StandardCharsets.UTF_8));
    }
    private int requests;
    private static final String FIXTURE = "userid=42; token=offline; KUGOU_API_MID=fixture";
    private KugouCollectionClient client(IntFunction<JSONObject> directory) {
        return new KugouCollectionClient((session, path, body, extra, encrypted, router) -> {
            assertEquals("/v7/get_all_list",path);
            assertEquals(979,body.optInt("total_ver",-1));
            assertEquals(2,body.optInt("type"));
            assertTrue(body.opt("userid") instanceof String);
            assertEquals("42",body.optString("userid"));
            assertEquals("1", extra.get("plat"));
            assertFalse(encrypted);
            assertEquals(100,body.optInt("pagesize"));
            requests++;
            return directory.apply(body.optInt("page"));
        }, (request,cookie) -> {throw new AssertionError("No write");},
        () -> {throw new AssertionError("No mutation");});
    }
    private List<KugouManagedCollection> read(JSONObject response) {
        return client(i -> response).library(FIXTURE,() -> Unit.INSTANCE);
    }
    private JSONObject result(JSONArray info) throws JSONException {
        return new JSONObject().put("status",1).put("error_code",0)
            .put("data",new JSONObject().put("info",info));
    }
    private JSONObject row(int id, int owner) throws JSONException {
        return new JSONObject().put("listid",id).put("list_create_userid",owner).put("name","night");
    }

    @Test public void privateFieldsNeverReachLog() throws JSONException {
        String text=log(new JSONObject().put("status",0).put("error_code",9123)
            .put("error","请完成安全验证 https://test.invalid/?private=test")
            .put("userid","123456789").put("data",new JSONObject()
                .put("info",new JSONArray().put(row(654321,42)))).toString());
        assertTrue(text.contains("error_code=9123"));
        assertTrue(text.contains("hint=verify"));
        assertTrue(text.contains("rows=1 valid=1"));
        for(String forbidden: new String[]{"123456789","654321","private","night","http:","https","验证"})
            assertFalse(text.contains(forbidden));
    }

    @Test public void malformedBodyNeverLeaks() {
        assertTrue(log("<html>not an API response</html>").endsWith("non_json"));
        assertFalse(log("sensitive").contains("sensitive"));
        assertTrue(log("{\"error_code\":\"private\"}").contains("error_code=-"));
    }

    @Test public void missingAndEmptyAreNotEquivalent() throws JSONException {
        assertTrue(log("{\"data\":{\"info\":[]}}").contains("info=array"));
        assertTrue(log("{\"data\":{\"info\":null}}").contains("info=null"));
        assertTrue(log("{\"data\":{}}").contains("info=missing"));
        assertTrue(read(result(new JSONArray())).isEmpty());
        assertThrows(PlatformApiException.class, () -> read(new JSONObject().put("status",1)
            .put("data",new JSONObject().put("count",4))));
    }

    @Test public void privateDirectorySharesOneResponseWithFourSections() throws JSONException {
        List<KugouManagedCollection> items=read(result(new JSONArray()
            .put(row(1,42).put("is_def",2)).put(row(2,42))
            .put(row(3,55)).put(row(4,55).put("source",2))));
        assertEquals(1,requests);
        assertEquals(4,items.size());
        assertTrue(items.get(0).getPlaylist().isPlatformFavorites());
        assertTrue(items.get(1).getCreated());
        assertTrue(items.get(2).getSavedPlaylist());
        assertTrue(items.get(3).getSavedAlbum());
    }

    @Test public void cancellationAfterFirstPageStopsTraffic() throws JSONException {
        JSONArray page=new JSONArray();
        for(int i=1;i<=100;i++)page.put(row(i,42));
        JSONObject response=result(page);
        assertThrows(CancellationException.class,()->client(i->response).library(FIXTURE,()->{
            if(requests>0)throw new CancellationException();
            return Unit.INSTANCE;
        }));
        assertEquals(1,requests);
    }

    @Test public void failedBusinessStatusNotEmptyList() {
        assertThrows(PlatformApiException.class,()->read(result(new JSONArray()).put("status",0).put("error_code",888)));
        assertEquals(1,requests);
    }

    @Test public void tablet30227IsNotASuccessfulEmptyDirectory() {
        String failure = "{\"status\":0,\"error_code\":30227}";
        String event = log(failure);
        assertTrue(event.contains("status=0 error_code=30227"));
        assertTrue(event.contains("data=missing info=missing"));
        PlatformApiException problem=assertThrows(PlatformApiException.class,()->read(new JSONObject(failure)));
        assertEquals(Integer.valueOf(30227),problem.getApiCode());
        assertEquals(1,requests);
    }

    @Test public void cooldownHonorsOwnerSessionAndExpiry() throws JSONException {
        long[] now = {1000L}, generation = {1L};
        JSONObject refused=new JSONObject().put("status",0).put("error_code",30227);
        DirectoryTransport guard = new DirectoryTransport((session,path,body,extra,encrypted,router)->{
            requests++;
            return refused;
        },()->now[0],()->generation[0]);
        KugouCollectionClient service=new KugouCollectionClient(guard,
            (r,c)->{throw new AssertionError();},()->{throw new AssertionError();});
        Runnable load = () -> service.library(FIXTURE,() -> Unit.INSTANCE);
        assertThrows(PlatformApiException.class,load::run);
        now[0]+=29999L;
        assertThrows(PlatformApiException.class,load::run);
        assertEquals(1,requests);
        now[0]++;
        assertThrows(PlatformApiException.class,load::run);
        assertEquals(2,requests);
        generation[0]++;
        assertThrows(PlatformApiException.class,load::run);
        assertEquals(3,requests);
        assertThrows(PlatformApiException.class,()->service.library(FIXTURE.replace("42","43"),()->Unit.INSTANCE));
        assertEquals(4,requests);
    }

    @Test public void invalidRowsOrOverlappingPagesCannotPublishPartialResults() throws JSONException {
        assertThrows(PlatformApiException.class,()->read(result(new JSONArray().put(row(1,42)).put(row(0,42)))));
        assertThrows(PlatformApiException.class,()->read(result(new JSONArray().put(row(1,42)).put(row(1,42)))));
        JSONObject truncated=result(new JSONArray());
        truncated.getJSONObject("data").put("count",3);
        assertThrows(PlatformApiException.class,()->read(truncated));
    }
}
