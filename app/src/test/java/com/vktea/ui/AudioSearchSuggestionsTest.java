package com.vktea.ui;

import static org.junit.Assert.*;
import com.vktea.audio.catalog.VkAudioTrack;
import org.junit.Test;
import java.util.Arrays;
import java.util.Collections;

public class AudioSearchSuggestionsTest {
    @Test public void suggestionsUseOnlyMatchingLoadedMetadataAndRemoveDuplicates() {
        VkAudioTrack first = new VkAudioTrack(1, 7, "Aurora", "Runaway", 1, "", "", true);
        VkAudioTrack second = new VkAudioTrack(2, 7, "AURORA", "Running", 1, "", "", true);
        assertEquals(Arrays.asList("Runaway", "Running"),
                AudioSearchSuggestions.select(Arrays.asList(first, second), "run", 4));
        assertEquals(Collections.singletonList("Aurora"),
                AudioSearchSuggestions.select(Arrays.asList(first, second), "aur", 4));
        assertTrue(AudioSearchSuggestions.select(Arrays.asList(first, second), "", 4).isEmpty());
        assertEquals(1, AudioSearchSuggestions.select(Arrays.asList(first, second), "run", 1).size());
    }
}
