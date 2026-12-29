package com.vktea.stories;

import org.json.JSONObject;

/** Ответ stories.get в двух видах, которые возвращает VK: объект владельца и массив историй. */
final class StorySamples {
    private StorySamples() { }

    static final String RESPONSE = "{\"response\":{\"count\":2,\"items\":["
            + "{\"id\":7,\"first_name\":\"Ann\",\"last_name\":\"S\","
            + "\"photo_100\":\"https://pp7.userapi.com/a7.png\",\"stories\":["
            + "{\"id\":101,\"owner_id\":7,\"type\":\"photo\",\"date\":1700000100,\"seen\":1,\"is_expired\":0,"
            + "\"photo\":{\"sizes\":[{\"type\":\"s\",\"url\":\"https://sun1-1.userapi.com/s.jpg\",\"width\":100,\"height\":100},"
            + "{\"type\":\"y\",\"url\":\"https://sun1-2.userapi.com/y.jpg\",\"width\":800,\"height\":1280}]}},"
            + "{\"id\":102,\"owner_id\":7,\"type\":\"video\",\"date\":1700000000,\"seen\":0,\"is_expired\":0,"
            + "\"access_key\":\"key102\",\"video\":{\"files\":{\"mp4_240\":\"https://vk.com/240.mp4\","
            + "\"mp4_720\":\"https://vk.com/720.mp4\"},\"first_frame\":[{\"url\":\"https://vk.com/f130.jpg\","
            + "\"width\":130},{\"url\":\"https://vk.com/f800.jpg\",\"width\":800}],\"duration\":12.5}}"
            + "]},"
            + "[{\"id\":201,\"owner_id\":-5,\"type\":\"photo\",\"date\":1699990000,\"seen\":0,\"is_expired\":1,"
            + "\"photo\":{\"sizes\":[{\"type\":\"m\",\"url\":\"https://sun1-3.userapi.com/m.jpg\",\"width\":160,\"height\":160}]}},"
            + "{\"id\":202,\"owner_id\":-5,\"type\":\"photo\",\"date\":1699995000,\"is_deleted\":1}]"
            + "],\"groups\":[{\"id\":5,\"name\":\"Tea Club\",\"photo_100\":\"https://pp7.userapi.com/g.png\"}]}}";

    static JSONObject response() throws Exception {
        return new JSONObject(RESPONSE);
    }
}
