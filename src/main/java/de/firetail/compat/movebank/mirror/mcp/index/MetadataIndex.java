package de.firetail.compat.movebank.mirror.mcp.index;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.firetail.compat.movebank.mirror.StudyJson;
import de.firetail.compat.movebank.mirror.mcp.MirrorDirectory;
import de.firetail.compat.movebank.mirror.reader.MirrorLayout;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.File;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * All study metadata of the mirror in memory, as typed tables ({@link StudyIndex} per study).
 * <ul>
 * <li>Loads in the background at startup. A caller that comes before the first load is done waits for
 *     it, up to {@code wait}, then gets an error saying so.</li>
 * <li>When the snapshot is older than {@code rescan}, one caller rescans the directory; callers that
 *     come meanwhile get the previous snapshot instead of waiting.</li>
 * <li>A rescan re-reads only study files whose mtime changed. A file that can't be read keeps its
 *     previous version and is retried next time (it may be half written while the mirror syncs).
 *     Which studies have event data is checked on every rescan, since events arrive without the study
 *     JSON changing.</li>
 * <li>Only files named like movebank-mirror writes them ({@code <12 digits>.json}) are read, and the
 *     study id inside must match the file name; anything else is reported in {@link Snapshot#problems}.</li>
 * </ul>
 */
@Component
public class MetadataIndex {

    private static final Logger log = LoggerFactory.getLogger(MetadataIndex.class);

    static final Pattern STUDY_FILE = Pattern.compile("(\\d{12})\\.json");
    static final Pattern LICENSE_FILE = Pattern.compile("(\\d{12})" + Pattern.quote(MirrorLayout.LICENSE_SUFFIX));

    /** A license record without study metadata in the mirror. */
    public record LicenseOnly(long id, String name) {}

    /** An immutable view of the index at one point in time. */
    public record Snapshot(SortedMap<Long, StudyIndex> studies, Set<Long> withEventData,
                           List<LicenseOnly> licenseOnly, List<String> problems, Instant scannedAt) {}

    private record Entry(long mtime, StudyIndex index) {}

    private final MirrorDirectory mirror;
    private final Duration wait;
    private final Duration rescanAfter;
    private final Clock clock;
    private final ObjectMapper mapper = new ObjectMapper();
    /** Held for a whole scan; package-private so a test can hold it. */
    final ReentrantLock lock = new ReentrantLock();
    private final Object startLock = new Object();
    private volatile CompletableFuture<Snapshot> first;
    private volatile Snapshot current;
    /** study file name → last successfully read version; guarded by {@link #lock} */
    private final Map<String, Entry> entries = new HashMap<>();
    /** studies read so far, readable without the lock (for the "still loading" message) */
    private final AtomicInteger readCount = new AtomicInteger();
    /** how many study files were parsed in total; for tests */
    final AtomicInteger parseCount = new AtomicInteger();

    @Autowired
    public MetadataIndex(MirrorDirectory mirror) {
        this(mirror, Duration.ofSeconds(20), Duration.ofSeconds(30), Clock.systemUTC());
    }

    MetadataIndex(MirrorDirectory mirror, Duration wait, Duration rescanAfter, Clock clock) {
        this.mirror = mirror;
        this.wait = wait;
        this.rescanAfter = rescanAfter;
        this.clock = clock;
    }

    /** Starts the first load in the background; called by Spring, harmless to call again. */
    @PostConstruct
    public void start() {
        synchronized (startLock) {
            if (first != null) return;
            first = CompletableFuture.supplyAsync(() -> {
                long t0 = System.nanoTime();
                Snapshot s = rescan();
                log.info("metadata index: {} studies in {} ms", s.studies().size(), (System.nanoTime() - t0) / 1_000_000);
                return s;
            }, r -> {
                Thread t = new Thread(r, "metadata-index");
                t.setDaemon(true);
                t.start();
            });
        }
    }

    /**
     * The current snapshot; when it is older than the rescan interval and no other caller is rescanning,
     * rescans first.
     * @throws IllegalStateException if the mirror directory isn't usable, or the first load takes too long
     */
    public Snapshot snapshot() {
        mirror.reader(); // fail fast with its message when the directory isn't configured or missing
        start();
        Snapshot s = current;
        if (s == null) {
            CompletableFuture<Snapshot> f = first;
            try {
                s = f.get(wait.toMillis(), TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                throw new IllegalStateException("The metadata index is still loading (" + readCount.get()
                        + " studies read so far). Try again in a minute.");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted while waiting for the metadata index");
            } catch (ExecutionException e) {
                synchronized (startLock) {
                    if (first == f) first = null; // let the next call try again
                }
                throw new IllegalStateException("Could not load the metadata index: " + e.getCause().getMessage(), e.getCause());
            }
        }
        if (isStale(s) && lock.tryLock()) {
            try {
                if (isStale(current)) s = scanLocked();
                else s = current;
            } finally {
                lock.unlock();
            }
        }
        return s;
    }

    private boolean isStale(Snapshot s) {
        return Duration.between(s.scannedAt(), clock.instant()).compareTo(rescanAfter) >= 0;
    }

    /** Rescans now, waiting for a scan in progress; publishes and returns the new snapshot. */
    Snapshot rescan() {
        lock.lock();
        try {
            return scanLocked();
        } finally {
            lock.unlock();
        }
    }

    private Snapshot scanLocked() {
        File base = mirror.reader().baseDir();
        File[] files = base.listFiles((d, name) -> name.endsWith(".json"));
        if (files == null) files = new File[0];
        Map<String, File> studyFiles = new HashMap<>();
        List<File> licenseFiles = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        for (File f : files) {
            if (STUDY_FILE.matcher(f.getName()).matches()) studyFiles.put(f.getName(), f);
            else if (LICENSE_FILE.matcher(f.getName()).matches()) licenseFiles.add(f);
            else problems.add(f.getName() + ": not a study or license file name, ignored");
        }
        entries.keySet().retainAll(studyFiles.keySet());
        for (File f : studyFiles.values()) {
            long mtime = f.lastModified();
            Entry old = entries.get(f.getName());
            if (old != null && old.mtime() == mtime) continue;
            Matcher m = STUDY_FILE.matcher(f.getName());
            m.matches();
            long fileId = Long.parseLong(m.group(1));
            try {
                parseCount.incrementAndGet();
                StudyJson sj = mapper.readValue(f, StudyJson.class);
                StudyIndex si = StudyIndex.of(sj);
                if (si.study().id() != fileId) {
                    problems.add(f.getName() + ": study id inside is " + (si.study().id() < 0 ? "missing" : si.study().id())
                            + ", not " + fileId + "; ignored");
                    entries.remove(f.getName());
                    continue;
                }
                entries.put(f.getName(), new Entry(mtime, si));
            } catch (Exception e) {
                problems.add(f.getName() + ": can't read (" + e.getMessage() + ")"
                        + (old != null ? "; using the previous version" : ""));
                log.warn("metadata index: can't read {}: {}", f, e.getMessage());
            }
        }
        readCount.set(entries.size());

        SortedMap<Long, StudyIndex> studies = new TreeMap<>();
        Set<Long> withEvents = new TreeSet<>();
        for (Entry e : entries.values()) {
            long id = e.index().study().id();
            studies.put(id, e.index());
            if (!MirrorLayout.tagDirs(MirrorLayout.studyDir(base, String.valueOf(id)), null).isEmpty()) {
                withEvents.add(id);
            }
        }
        List<LicenseOnly> licenseOnly = new ArrayList<>();
        for (File f : licenseFiles) {
            Matcher m = LICENSE_FILE.matcher(f.getName());
            m.matches();
            long id = Long.parseLong(m.group(1));
            if (studies.containsKey(id)) continue;
            try {
                @SuppressWarnings("unchecked")
                Map<String, Object> lic = mapper.readValue(f, Map.class);
                Object name = lic.get("studyName");
                licenseOnly.add(new LicenseOnly(id, name == null ? "" : String.valueOf(name)));
            } catch (Exception e) {
                problems.add(f.getName() + ": can't read (" + e.getMessage() + ")");
            }
        }
        licenseOnly.sort((a, b) -> Long.compare(a.id(), b.id()));
        Collections.sort(problems);
        Snapshot s = new Snapshot(Collections.unmodifiableSortedMap(studies), Collections.unmodifiableSet(withEvents),
                List.copyOf(licenseOnly), List.copyOf(problems), clock.instant());
        current = s;
        return s;
    }
}
