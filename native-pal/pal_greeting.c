#include <fcntl.h>
#include <stdio.h>
#include <sys/types.h>
#include <unistd.h>
#include <dlfcn.h>
#include "PalApi.h"

static void report(const char *step, long result) {
    char message[96];
    int length = snprintf(message, sizeof(message), "%s=%ld\n", step, result);
    if (length > 0 && (size_t) length < sizeof(message)) {
        write(STDOUT_FILENO, message, (size_t) length);
    }
}

static int on_event(pal_stream_handle_t *stream, uint32_t event, uint32_t *data,
                    uint32_t length, uint64_t cookie) {
    (void) stream; (void) event; (void) data; (void) length; (void) cookie;
    return 0;
}

int probe_main(int argc, char *argv[]) {
    if (argc != 1 && argc != 2) {
        return 1;
    }
    void *library = dlopen("/vendor/lib64/libpalclient.so", RTLD_NOW);
    report("PAL_LIBRARY_LOADED", library != NULL);
    if (!library) {
        return 2;
    }
    __typeof__(&pal_stream_open) open_stream = dlsym(library, "pal_stream_open");
    __typeof__(&pal_stream_close) close_stream = dlsym(library, "pal_stream_close");
    __typeof__(&pal_stream_start) start_stream = dlsym(library, "pal_stream_start");
    __typeof__(&pal_stream_stop) stop_stream = dlsym(library, "pal_stream_stop");
    __typeof__(&pal_stream_write) write_stream = dlsym(library, "pal_stream_write");
    __typeof__(&pal_stream_set_buffer_size) set_buffer_size =
            dlsym(library, "pal_stream_set_buffer_size");
    if (!open_stream || !close_stream || !start_stream || !stop_stream ||
        !write_stream || !set_buffer_size) {
        dlclose(library);
        return 3;
    }
    report("PAL_PLAYBACK_SYMBOLS_RESOLVED", 1);
    if (argc == 1) {
        dlclose(library);
        return 0;
    }

    int input = open(argv[1], O_RDONLY | O_CLOEXEC);
    if (input < 0) {
        report("GREETING_FILE_UNAVAILABLE", input);
        dlclose(library);
        return 4;
    }
    // Qualcomm's HIDL wrapper always marshals one file descriptor, even
    // for inline PCM. Supply a valid, unused descriptor instead of stdin.
    int inline_handle = open("/dev/null", O_RDONLY | O_CLOEXEC);
    if (inline_handle < 0) {
        report("PAL_INLINE_HANDLE_FAILED", inline_handle);
        close(input);
        dlclose(library);
        return 4;
    }
    struct pal_media_config format = {
        .sample_rate = 48000, .bit_width = 16, .aud_fmt_id = PAL_AUDIO_FMT_PCM_S16_LE,
        .ch_info = {.channels = 2, .ch_map = {PAL_CHMAP_CHANNEL_FL, PAL_CHMAP_CHANNEL_FR}}
    };
    struct pal_stream_attributes attributes = {
        .type = PAL_STREAM_VOICE_CALL_MUSIC, .direction = PAL_AUDIO_OUTPUT,
        .out_media_config = format
    };
    // Qualcomm's reference HAL maps Telephony TX to PAL_DEVICE_NONE for this
    // stream. The active voice session, rather than a local device, is the sink.
    struct pal_device device = {.id = PAL_DEVICE_NONE, .config = format};
    pal_stream_handle_t *stream = NULL;
    int result = open_stream(&attributes, 1, &device, 0, NULL, on_event, 0, &stream);
    report("PAL_OPEN", result);
    if (result != 0 || !stream) {
        close(inline_handle);
        close(input);
        dlclose(library);
        return 5;
    }

    unsigned char audio[3840];
    pal_buffer_config_t buffer_config = {.buf_count = 4, .buf_size = sizeof(audio)};
    result = set_buffer_size(stream, NULL, &buffer_config);
    report("PAL_BUFFER_CONFIG", result);
    int exit_code = 6;
    if (result == 0) {
        result = start_stream(stream);
        report("PAL_START", result);
        exit_code = 7;
        if (result == 0) {
            long sent = 0;
            ssize_t count;
            while ((count = read(input, audio, sizeof(audio))) > 0) {
                struct pal_buffer buffer = {
                    .buffer = audio, .size = (size_t) count,
                    .alloc_info = {.alloc_handle = inline_handle}
                };
                ssize_t accepted = write_stream(stream, &buffer);
                if (accepted != count) {
                    report("PAL_WRITE", accepted);
                    break;
                }
                sent += accepted;
            }
            exit_code = (count == 0 && sent > 0) ? 0 : 8;
            report("PAL_PCM_BYTES_WRITTEN", sent);
            usleep(150000);
            result = stop_stream(stream);
            report("PAL_STOP", result);
            if (result != 0 && exit_code == 0) {
                exit_code = 9;
            }
        }
    }
    result = close_stream(stream);
    report("PAL_CLOSE", result);
    close(inline_handle);
    close(input);
    dlclose(library);
    return result != 0 && exit_code == 0 ? 10 : exit_code;
}
