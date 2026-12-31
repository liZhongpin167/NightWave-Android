package io.github.lizhongpin167.nightwave.provider.kugou;

import com.musicone.source.kugou.KugouCollectionClientKt;
import com.musicone.source.kugou.KugouManagedCollection;
import com.musicone.source.kugou.MusicPlaylist;
import com.musicone.source.sdk.SourceLibrarySection;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

// Display-only compatibility with the directory already on disk in KG16R2.
// Ask the bundled mapper to classify each entry, but never ask it to fetch
// favorite tracks or start the SDK's CACHE_FIRST background network refresh.
final class KgPreviousDirectory {
    static JSONObject project(JSONObject previous, String owner, String key) throws JSONException {
        if (previous.getInt("schema") != 1 || !owner.equals(previous.getString("account"))) return null;
        JSONArray rows = previous.getJSONArray("rows");
        if (rows.length() > 10000) return null;
        JSONObject result = new JSONObject().put("version", 1).put("owner", key);
        for (SourceLibrarySection section : SourceLibrarySection.values())
            result.put(section.name(), new JSONArray());
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            KugouManagedCollection entry = KugouCollectionClientKt.kugouManagedCollection(
                row.getJSONObject("raw"), row.getLong("version"), owner);
            if (entry == null) return null;
            MusicPlaylist list = entry.getPlaylist();
            SourceLibrarySection section;
            String id = list.getId();
            String subtitle = "";
            if (list.isPlatformFavorites()) section = SourceLibrarySection.FAVORITE_TRACKS;
            else if (entry.getCreated()) section = SourceLibrarySection.CREATED_COLLECTIONS;
            else if (entry.getSavedPlaylist()) section = SourceLibrarySection.SAVED_COLLECTIONS;
            else if (entry.getSavedAlbum()) {
                section = SourceLibrarySection.SAVED_ALBUMS;
                String album = entry.getAlbumId();
                if (album != null) id = "kugou-album:" + album;
                subtitle = entry.getAlbumAuthors();
            } else continue;
            result.getJSONArray(section.name()).put(new JSONObject().put("id", id)
                .put("title", list.getTitle()).put("count", list.getCount())
                .put("subtitle", subtitle).put("cover", list.getArtworkUrl()));
        }
        return result;
    }
}
