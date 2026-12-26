package com.nstut.simplyscreens.helpers;

import com.nstut.packetweave.api.OutboundTransfers;
import com.nstut.packetweave.api.TransferId;
import com.nstut.packetweave.api.TransferLimits;
import com.nstut.packetweave.api.TransferRegistry;
import com.nstut.simplyscreens.Config;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongSupplier;

/** Image metadata policy around PacketWeave's bounded receiver. Used by every client target. */
public final class MediaDownloadReceiver {
    private static final UUID SERVER = new UUID(0, 0);
    private final TransferRegistry transfers;
    private final long byteLimit;
    private final Map<UUID, Header> headers = new HashMap<>();
    private final Map<UUID, UUID> generations = new HashMap<>();

    public MediaDownloadReceiver() {
        this(new TransferLimits(OutboundTransfers.CHUNK_BYTES, Config.MAX_UPLOAD_SIZE_LIMIT,
                32, 32, 128L * 1024 * 1024, Duration.ofSeconds(30)), System::nanoTime);
    }

    MediaDownloadReceiver(TransferLimits limits, LongSupplier clock) {
        byteLimit = limits.transferBytes();
        transfers = new TransferRegistry(limits, (id, operation) -> true, clock);
    }

    private TransferId id(UUID image) { return new TransferId("simply_screens_download", SERVER, image); }

    /** Establish the new request before sending it; queued old workers cannot recreate its receiver. */
    public synchronized void expect(UUID image, UUID request) {
        cancel(image);
        generations.put(image, request);
    }

    public synchronized Download accept(UUID image, UUID request, int index, int count, byte[] bytes, String extension) {
        return admit(image, request, index, count, bytes, extension) == 0 ? finish(image, request) : null;
    }

    public synchronized Download accept(UUID image, int index, int count, byte[] bytes, String extension) {
        reapExpired();
        return store(image, index, count, bytes, extension) == 0 ? assemble(image) : null;
    }

    /** Positive credit follows a bounded copy. Zero defers the final receipt until cache publication. */
    public synchronized long admit(UUID image, UUID request, int index, int count, byte[] bytes, String extension) {
        reapExpired();
        if (!request.equals(generations.get(image))) return -1;
        return store(image, index, count, bytes, extension);
    }

    private long store(UUID image, int index, int count, byte[] bytes, String extension) {
        TransferId id = id(image);
        if ((index == 0 && !isImageExtension(extension)) || (index != 0 && extension != null)) {
            cancel(image);
            return -1;
        }
        Header header = headers.get(image);
        if (header == null) {
            if (!transfers.beginBounded(id, count, byteLimit)) return -1;
            header = new Header(count);
            headers.put(image, header);
        }
        if (header.count != count || !transfers.accept(id, index, bytes)) {
            cancel(image);
            return -1;
        }
        if (index == 0) header.extension = extension;
        header.receivedBytes += bytes.length;
        return ++header.receivedChunks == count ? 0 : header.receivedBytes;
    }

    /** Only the cache worker joins the potentially large image, and only for its own request. */
    public synchronized Download finish(UUID image, UUID request) {
        if (!request.equals(generations.get(image))) return null;
        Download result = assemble(image);
        if (result != null) generations.remove(image, request);
        return result;
    }

    private Download assemble(UUID image) {
        byte[] result = transfers.complete(id(image));
        if (result == null) return null;
        return new Download(headers.remove(image).extension, result);
    }

    /** Request timers cover a missing response; an active receiver uses its idle expiry instead. */
    public synchronized boolean requestIfIdle(UUID image, TransferRequestCoordinator<UUID> requests, Runnable starter) {
        return !transfers.contains(id(image)) && requests.tryStart(image, starter);
    }

    public synchronized boolean isPending(UUID image) { return transfers.contains(id(image)); }
    public synchronized void cancel(UUID image) { transfers.cancel(id(image)); headers.remove(image); generations.remove(image); }
    public synchronized void clear() { transfers.clear(); headers.clear(); generations.clear(); }
    public synchronized List<UUID> reapExpired() {
        transfers.reapExpired();
        List<UUID> expired = new ArrayList<>();
        headers.keySet().removeIf(image -> {
            if (transfers.contains(id(image))) return false;
            expired.add(image);
            generations.remove(image);
            return true;
        });
        return expired;
    }

    private static boolean isImageExtension(String extension) {
        return "ssv".equals(extension) || "gif".equals(extension) || "png".equals(extension) || "jpg".equals(extension) || "jpeg".equals(extension);
    }
    private static final class Header {
        final int count;
        int receivedChunks;
        long receivedBytes;
        String extension;
        Header(int count) { this.count = count; }
    }
    public record Download(String extension, byte[] bytes) { }
}
