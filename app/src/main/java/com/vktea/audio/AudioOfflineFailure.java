package com.vktea.audio;

import android.content.Context;

import com.vktea.R;

import java.io.IOException;
import java.net.SocketTimeoutException;

/** Sanitized failure categories; never attach a URL, server body or nested exception. */
final class AudioOfflineFailure extends IOException {
    enum Reason { HLS_UNSUPPORTED, HLS_INVALID, HLS_PROTECTED, UNSUPPORTED_AUDIO,
        LIMIT, RESPONSE, STORAGE, NO_SPACE, NETWORK, TIMEOUT, IO, HTTP, CANCELLED }

    final Reason reason;
    final int status;

    AudioOfflineFailure(Reason reason) { this(reason, 0); }

    private AudioOfflineFailure(Reason reason, int status) {
        super(reason.name());
        this.reason = reason;
        this.status = status;
    }

    static AudioOfflineFailure http(int status) {
        return new AudioOfflineFailure(Reason.HTTP, status >= 100 && status <= 599 ? status : 0);
    }

    static AudioOfflineFailure network(IOException error) {
        return new AudioOfflineFailure(error instanceof SocketTimeoutException ? Reason.TIMEOUT : Reason.NETWORK);
    }

    String describe(Context context) {
        switch (reason) {
            case HTTP:
                if (status == 401 || status == 403) return context.getString(R.string.audio_offline_http_denied, status);
                if (status == 404) return context.getString(R.string.audio_offline_http_missing);
                if (status == 429) return context.getString(R.string.audio_offline_http_limited);
                if (status >= 300 && status < 400) return context.getString(R.string.audio_offline_http_redirect, status);
                if (status >= 500) return context.getString(R.string.audio_offline_http_server, status);
                return status == 0 ? context.getString(R.string.audio_offline_invalid_response)
                        : context.getString(R.string.audio_offline_http_other, status);
            case NETWORK: return context.getString(R.string.audio_offline_network_error);
            case TIMEOUT: return context.getString(R.string.audio_offline_timeout);
            case IO: return context.getString(R.string.audio_offline_io_error);
            case HLS_PROTECTED: return context.getString(R.string.audio_offline_hls_protected);
            case HLS_UNSUPPORTED: return context.getString(R.string.audio_offline_hls_unsupported);
            case HLS_INVALID: return context.getString(R.string.audio_offline_hls_invalid);
            case UNSUPPORTED_AUDIO: return context.getString(R.string.audio_offline_unsupported_audio);
            case LIMIT: return context.getString(R.string.audio_offline_limit);
            case STORAGE: return context.getString(R.string.audio_offline_storage_error);
            case NO_SPACE: return context.getString(R.string.audio_offline_no_space);
            case RESPONSE: return context.getString(R.string.audio_offline_invalid_response);
            case CANCELLED: return context.getString(R.string.audio_offline_cancelled);
            default: return context.getString(R.string.audio_offline_generic_error);
        }
    }
}
