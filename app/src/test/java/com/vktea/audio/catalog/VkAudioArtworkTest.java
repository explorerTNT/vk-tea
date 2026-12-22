package com.vktea.audio.catalog;

import static org.junit.Assert.*;

import com.vktea.audio.AudioArtworkSources;
import org.json.JSONArray;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class VkAudioArtworkTest {
    @Test public void acceptsOnlyVkHttpsImagesWithoutCredentialsOrRedirectTricks() {
        assertTrue(AudioArtworkSources.safeUrl("https://sun9-1.userapi.com/cover.jpg?key=synthetic"));
        for (String url : new String[]{"http://userapi.com/a", "https://userapi.com.evil.example/a",
                "https://userapi.com@evil.example/a", "https://u:p@userapi.com/a",
                "https://userapi.com:8080/a", "https://userapi.com/a#fragment", "file:///cover"}) {
            assertFalse(url, AudioArtworkSources.safeUrl(url));
        }
    }

    @Test public void parsesTrustedCoverWithoutPuttingSignedUrlInMediaSession() throws Exception {
        JSONArray rows = new JSONArray("[{\"id\":8,\"owner_id\":42,\"album\":{\"thumb\":{"
                + "\"photo_600\":\"https://evil.example/x\",\"photo_300\":\"https://sun9.userapi.com/c.jpg?key=synthetic\"}}}]");
        VkAudioTrack track = DefaultVkAudioRepository.parseTracks(rows).get(0);
        assertEquals("https://sun9.userapi.com/c.jpg?key=synthetic", track.artworkUrl);
        assertNull(track.toMediaItem().mediaMetadata.artworkUri);
        assertNull(track.toMediaItem().mediaMetadata.artworkData);
    }
}
