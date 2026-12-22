package io.github.almostfelix.replaymcp.command;

import java.util.LinkedHashMap;
import java.util.Map;

/** Registry of render jobs started in this session (the most recent {@value #MAX_JOBS} are kept). */
public final class RenderJobs {
    static final int MAX_JOBS = 32;

    private final Map<String, RenderJob> jobs = new LinkedHashMap<>();
    private int nextId = 1;
    private RenderJob active;

    /** Creates and registers a new running job. */
    public synchronized RenderJob create(String outputPath, int estimatedTotalFrames) {
        RenderJob job = new RenderJob("r" + nextId++, outputPath, estimatedTotalFrames);
        jobs.put(job.id(), job);
        if (jobs.size() > MAX_JOBS) {
            jobs.remove(jobs.keySet().iterator().next());
        }
        active = job;
        return job;
    }

    /** Looks up a job. */
    public synchronized RenderJob get(String id) throws RpcException {
        RenderJob job = jobs.get(id);
        if (job == null) {
            throw RpcException.notFound("Unknown render job: " + id);
        }
        return job;
    }

    /** The running job, or {@code null}. */
    public synchronized RenderJob active() {
        return active != null && active.isRunning() ? active : null;
    }
}
