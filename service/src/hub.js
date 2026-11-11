/**
 * Real-time fan-out over Server-Sent Events.
 *
 * Events are published after the database transaction that caused them has committed, so a
 * subscriber never sees an update that was rolled back. Each subscriber is authenticated once
 * and only receives events addressed to them.
 */
export class Hub {
  constructor() {
    this.clients = new Map();
    this.nextId = 1;
  }

  /** Opens a stream for one signed-in person and returns the unsubscribe function. */
  subscribe(res, userId, headers = {}) {
    res.writeHead(200, {
      'Content-Type': 'text/event-stream; charset=utf-8',
      'Cache-Control': 'no-store',
      Connection: 'keep-alive',
      'X-Accel-Buffering': 'no',
      ...headers,
    });
    res.write(`event: ready\ndata: ${JSON.stringify({ userId })}\n\n`);
    const id = this.nextId++;
    this.clients.set(id, { res, userId });
    const heartbeat = setInterval(() => {
      if (!res.writableEnded) res.write(': keep-alive\n\n');
    }, 25_000);
    const close = () => {
      clearInterval(heartbeat);
      this.clients.delete(id);
    };
    res.on('close', close);
    res.on('error', close);
    return close;
  }

  /** Publishes to the people the event is for. Unknown recipients are simply not addressed. */
  publish(userIds, event) {
    const targets = new Set((userIds ?? []).filter(Boolean));
    if (!targets.size) return 0;
    const payload = `event: ${event.type}\ndata: ${JSON.stringify(event)}\n\n`;
    let sent = 0;
    for (const client of this.clients.values()) {
      if (!targets.has(client.userId)) continue;
      if (client.res.writableEnded) continue;
      client.res.write(payload);
      sent += 1;
    }
    return sent;
  }

  get size() { return this.clients.size; }
}
