// The tools a session under a project host gets (see hosts.ts), as an
// in-process MCP server named reins: remote_exec for a command that ends
// soon, remote_job_* for one that does not. A job runs detached on the
// host, its log and exit code kept under ~/.cache/reins-jobs/<id> there,
// so it outlives the ssh link, this session and a harness restart.
import { randomBytes } from 'node:crypto';
import { resolve } from 'node:path';
import { createSdkMcpServer, tool } from '@anthropic-ai/claude-agent-sdk';
import { z } from 'zod';
import { inside, refuseRemote, remoteDir, shq, sshArgs, sshExec, type Exec, type ProjectHost } from './hosts.js';

const EXEC_DEFAULT_S = 120;
const EXEC_MAX_S = 30 * 60;
const WAIT_MAX_S = 10 * 60;
const JOB_ID = /^[a-z0-9][a-z0-9-]{2,40}$/;
const JOBS = '~/.cache/reins-jobs';

type Result = { content: Array<{ type: 'text'; text: string }>; isError?: boolean };
const text = (t: string, isError = false): Result => ({ content: [{ type: 'text', text: t }], ...(isError ? { isError } : {}) });

export interface HostToolDeps {
  exec?: Exec; newId?: () => string;
  onStarted?: (id: string) => void;   // a job began
  onEnded?: (id: string) => void;     // the session was told a job is over
}
// a status that says the job is over, one way or another
export const jobOver = (status: string) => /^(finished|stopped|gone|no such job)/.test(status);

// the handlers, apart from the SDK wrapping, so tests call them directly
export function hostHandlers(h: ProjectHost, cwd: string, d: HostToolDeps = {}) {
  const exec = d.exec ?? sshExec;
  const newId = d.newId ?? (() => `${Date.now().toString(36)}-${randomBytes(3).toString('hex')}`);

  // where on the host a call works: the session's directory there, or the
  // one matching [dir] (relative to the session's, or absolute under the root)
  const where = (dir?: string): string | { error: string } => {
    const local = dir ? resolve(cwd, dir) : resolve(cwd);
    if (!inside(local, h.root)) return { error: `${local} is not under ${h.root}; remote tools work only in the project's tree` };
    return remoteDir(h, local)!;
  };
  const shown = (r: { code: number | null; out: string; truncated: boolean; timedOut: boolean }, limit: number) => {
    const head = r.timedOut || r.code === 124 ? `timed out after ${limit} s (the command was stopped; use remote_job_start for long ones)`
      : r.code === 255 ? `ssh to ${h.ssh} failed (exit 255)`
      : `exit ${r.code ?? 'unknown'}`;
    return `${head}${r.truncated ? ' (output cut to its end)' : ''}\n${r.out}`;
  };

  return {
    async exec(a: { command: string; dir?: string; timeout_seconds?: number }): Promise<Result> {
      const no = refuseRemote(a.command);
      if (no) return text(no, true);
      const dir = where(a.dir);
      if (typeof dir !== 'string') return text(dir.error, true);
      const limit = Math.min(Math.max(1, Math.floor(a.timeout_seconds ?? EXEC_DEFAULT_S)), EXEC_MAX_S);
      // the far side enforces the limit; this side's is the backstop
      const r = await exec(sshArgs(h, dir, a.command, limit), { timeoutMs: (limit + 20) * 1000 });
      return text(shown(r, limit), r.code !== 0);
    },

    async jobStart(a: { command: string; dir?: string }): Promise<Result> {
      const no = refuseRemote(a.command);
      if (no) return text(no, true);
      const dir = where(a.dir);
      if (typeof dir !== 'string') return text(dir.error, true);
      const id = newId();
      // the command goes to a file, so it is quoted once; setsid makes the
      // job its own process group, which stop signals whole
      const script = [
        // jobs over two weeks old go: their logs are not kept for ever
        `find ${JOBS} -mindepth 1 -maxdepth 1 -type d -mtime +14 -exec rm -rf {} + 2>/dev/null`,
        `d=${JOBS}/${id}`, 'mkdir -p "$d"', `printf '%s\\n' ${shq(a.command)} > "$d/cmd"`, `printf '%s\\n' "$PWD" > "$d/dir"`,
        `nohup setsid bash -c 'bash -l "$1/cmd" > "$1/log" 2>&1; echo $? > "$1/exit"' _ "$d" > /dev/null 2>&1 < /dev/null &`,
        'echo $! > "$d/pid"', 'echo started',
      ].join('\n');
      const r = await exec(sshArgs(h, dir, script), { timeoutMs: 30_000 });
      if (r.code !== 0) return text(`the job did not start: ${shown(r, 30)}`, true);
      d.onStarted?.(id);
      return text(`started job ${id} on ${h.ssh} in ${dir}. You will be told when it ends; to look sooner, remote_job_status (id "${id}", wait_seconds up to ${WAIT_MAX_S}).`);
    },

    async jobStatus(a: { id: string; wait_seconds?: number; tail_lines?: number }, signal?: AbortSignal): Promise<Result> {
      if (!JOB_ID.test(a.id)) return text('not a job id', true);
      const wait = Math.min(Math.max(0, Math.floor(a.wait_seconds ?? 0)), WAIT_MAX_S);
      const lines = Math.min(Math.max(1, Math.floor(a.tail_lines ?? 40)), 400);
      const script = [
        `d=${JOBS}/${a.id}`, '[ -d "$d" ] || { echo "no such job"; exit 3; }',
        `i=0; while [ ! -f "$d/exit" ] && [ $i -lt ${wait} ]; do sleep 2; i=$((i+2)); done`,
        'if [ -f "$d/exit" ]; then echo "finished: exit $(cat "$d/exit")"; elif [ -f "$d/stopped" ]; then echo "stopped"; elif kill -0 "$(cat "$d/pid")" 2>/dev/null; then echo "running"; else echo "gone: no exit code and no process (the host restarted, or it was killed)"; fi',
        `echo "--- last ${lines} lines of the log"`, `tail -n ${lines} "$d/log" 2>/dev/null`,
      ].join('; ');
      const r = await exec(sshArgs(h, h.remoteRoot, script), { timeoutMs: (wait + 30) * 1000, signal });
      if (jobOver(r.out)) d.onEnded?.(a.id);
      return text(r.code === 0 || jobOver(r.out) ? r.out : shown(r, wait + 30), r.code !== 0);
    },

    async jobStop(a: { id: string }): Promise<Result> {
      if (!JOB_ID.test(a.id)) return text('not a job id', true);
      const script = [
        `d=${JOBS}/${a.id}`, '[ -d "$d" ] || { echo "no such job"; exit 3; }',
        '[ -f "$d/exit" ] && { echo "already finished: exit $(cat "$d/exit")"; exit 0; }',
        'p=$(cat "$d/pid"); touch "$d/stopped"; kill -TERM -- "-$p" 2>/dev/null || kill -TERM "$p" 2>/dev/null || { echo "no process to stop"; exit 0; }', 'echo "stop sent"',
      ].join('; ');
      const r = await exec(sshArgs(h, h.remoteRoot, script), { timeoutMs: 30_000 });
      return text(r.code === 0 ? r.out : shown(r, 30), r.code !== 0);
    },
  };
}

export const isJobId = (x: unknown): x is string => typeof x === 'string' && JOB_ID.test(x);

export function hostTools(h: ProjectHost, cwd: string, d: HostToolDeps = {}) {
  const on = hostHandlers(h, cwd, d);
  const dirHelp = `a directory under ${h.root}, relative to the session's or absolute; default the session's`;
  return createSdkMcpServer({
    name: 'reins',
    version: '1',
    tools: [
      tool('remote_exec',
        `Run a shell command on ${h.ssh}, where this project lives, in the directory there that matches the session's, in a login shell. Returns the exit code and the output (its end, when long). For builds, tests, package managers, containers and anything else that needs the project's own environment. Stopped at timeout_seconds (default ${EXEC_DEFAULT_S}, at most ${EXEC_MAX_S}); for longer work use remote_job_start.`,
        { command: z.string().min(1).describe('the shell command line'),
          dir: z.string().optional().describe(dirHelp),
          timeout_seconds: z.number().optional().describe(`default ${EXEC_DEFAULT_S}, at most ${EXEC_MAX_S}`) },
        a => on.exec(a)),
      tool('remote_job_start',
        `Start a long shell command on ${h.ssh}, detached: it keeps running there whatever happens to this session. Returns a job id for remote_job_status.`,
        { command: z.string().min(1).describe('the shell command line'), dir: z.string().optional().describe(dirHelp) },
        a => on.jobStart(a)),
      tool('remote_job_status',
        `Whether a job started with remote_job_start is running or finished (with its exit code), and the end of its log. With wait_seconds it waits that long for the job to finish first: use that, not a sleep loop.`,
        { id: z.string().describe('the job id'),
          wait_seconds: z.number().optional().describe(`wait up to this long for it to finish; at most ${WAIT_MAX_S}`),
          tail_lines: z.number().optional().describe('log lines to return (40)') },
        a => on.jobStatus(a)),
      tool('remote_job_stop', 'Stop a job started with remote_job_start: its whole process group is sent TERM.',
        { id: z.string().describe('the job id') }, a => on.jobStop(a)),
    ],
  });
}
