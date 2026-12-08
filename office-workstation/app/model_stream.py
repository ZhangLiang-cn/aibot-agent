"""Completion streaming with a cancellable watchdog and exact retry-boundary matching."""
from __future__ import annotations

import asyncio
from contextlib import suppress
import json
import re

import httpx

DONE = {'stop', 'end_turn', 'completed', 'eos', 'eos_token'}
LIMIT = {'length', 'max_tokens', 'max_output_tokens'}
TRANSIENT = {502, 503, 504}
START_TIMEOUT = 90.0
RECOVERY_START_TIMEOUT = 60.0
RECOVERY_TAIL_CHARS = 480
IDLE_TIMEOUT = 15.0
POLL_INTERVAL = .20
FLUSH_INTERVAL = .075


class StreamIdle(TimeoutError):
    """The gateway stopped producing useful stream events."""


class RetryGateway(Exception):
    """A potentially transient upstream transport response."""


class DisagreeingReplay(Exception):
    """The gateway restarted the entire answer and then changed the prefix."""


class Decoder:
    """Decode standard SSE, single-data-line gateway SSE, and plain JSON."""

    def __init__(self):
        self.event = ''
        self.parts = []
        self.raw = []
        self.raw_size = 0
        self.parts_size = 0

    def packet(self, text):
        try:
            msg = json.loads(text)
        except ValueError:
            return None
        if not isinstance(msg, dict):
            return None
        if self.event:
            msg['_sse_event'] = self.event
            self.event = ''
        return msg

    def flush_event(self):
        if self.parts:
            msg = self.packet('\n'.join(self.parts))
            self.parts.clear()
            self.parts_size = 0
            self.event = ''
            return msg
        if self.event in ('done', 'message_stop', 'response.completed'):
            self.event = ''
            return {'_terminal': True}
        self.event = ''
        return None

    def feed(self, line):
        if not line:
            return self.flush_event()
        if line.startswith(':'):
            return None
        if line.startswith('event:'):
            self.event = line[6:].strip()
        elif line.startswith('data:'):
            bit = line[5:].lstrip()
            if bit == '[DONE]':
                return {'_terminal': True}
            if not self.parts:
                msg = self.packet(bit)
                if msg is not None:
                    return msg
            self.parts_size += len(bit)
            if self.parts_size > 8_000_000:
                raise ValueError('模型返回的单条数据过大。')
            self.parts.append(bit)
        elif line.strip().startswith(('{', '[')) or self.raw:
            self.raw_size += len(line)
            if self.raw_size > 8_000_000:
                raise ValueError('模型返回的非流式数据过大。')
            self.raw.append(line)
        return None

    def finish(self):
        msg = self.flush_event()
        if msg is not None:
            yield msg
        if self.raw:
            msg = self.packet('\n'.join(self.raw))
            if msg is not None:
                msg['_whole_http_json'] = True
                yield msg


def chunks(response):
    """Synchronous decoder retained for local adapters/tests."""
    decoder = Decoder()
    for line in response.iter_lines():
        msg = decoder.feed(line)
        if msg is not None:
            yield msg
            if msg.get('_terminal'):
                return
    yield from decoder.finish()


def unpack(msg):
    if msg.get('_terminal'):
        return '', '', 'stop', False
    typ = msg.get('type') or msg.get('_sse_event')
    if typ in ('response.completed', 'message_stop', 'done'):
        return '', '', 'stop', False
    if typ == 'response.incomplete':
        status = msg.get('response')
        info = status.get('incomplete_details') if isinstance(status, dict) else None
        return '', '', ('length' if isinstance(info, dict) and info.get('reason') in LIMIT else 'error'), False
    if typ in ('error', 'response.failed') or msg.get('error'):
        return '', '', 'error', False
    if typ == 'response.output_text.delta' and isinstance(msg.get('delta'), str):
        return msg['delta'], '', '', False
    choices = msg.get('choices')
    primary = choices[0] if isinstance(choices, list) and choices else None
    if not isinstance(primary, dict):
        return '', '', '', False
    part = primary.get('delta') or primary.get('message') or {}
    final_message = bool(primary.get('message') and not primary.get('delta'))
    if not isinstance(part, dict):
        part = {}
    finish = str(primary.get('finish_reason') or '')
    if not finish and msg.get('_whole_http_json') and final_message:
        finish = 'stop'
    text = part.get('content') or primary.get('text') or ''
    why = part.get('reasoning_content') or part.get('reasoning') or ''
    return (text if isinstance(text, str) else '', why if isinstance(why, str) else '', finish, final_message)


def last_overlap(before, new):
    """Exact longest old suffix = new prefix. Ignore coincidental 1–3 chars."""
    if before and new.startswith(before):
        return len(before)
    cap = min(len(before), len(new), 16_000)
    if cap < 4:
        return 0
    pattern = new[:cap]
    # Prefix function (KMP): even a long, repetitive generated response is O(n).
    pi = [0] * cap
    n = 0
    for i in range(1, cap):
        while n and pattern[n] != pattern[i]:
            n = pi[n - 1]
        if pattern[n] == pattern[i]:
            n += 1
        pi[i] = n
    n = 0
    for ch in before[-cap:]:
        while n and (n == cap or pattern[n] != ch):
            n = pi[n - 1]
        if n < cap and pattern[n] == ch:
            n += 1
    return n if n >= 4 else 0


class Boundary:
    """Hold only text whose exact duplication status is still ambiguous."""

    def __init__(self, prior):
        self.prior = prior
        self.tail = prior[-16_000:]
        self.front = ''
        self.resolved = not prior

    def feed(self, text='', *, final=False):
        if self.resolved:
            return text
        self.front += text
        front = self.front
        if not front:
            return ''
        if not final and (self.prior.startswith(front) or front in self.tail):
            return ''
        self.front = ''
        self.resolved = True
        if self.prior.startswith(front):
            # An exact replay ended before reaching any new text.
            return ''
        dup = last_overlap(self.prior, front)
        if not dup and len(front) >= 24 and self.prior.startswith(front[:24]):
            # Treat a contradictory restart as incomplete, not a continuation.
            raise DisagreeingReplay()
        return front[dup:]


async def _feed(client, req, url, headers, compatibility, emit):
    # Remember negotiated options on this one completion, including its retry.
    original = req
    for i in range(4):
        req = dict(original)
        for name in compatibility['drop']:
            req.pop(name, None)
        if compatibility.get('rename') and 'max_tokens' in original:
            req['max_completion_tokens'] = original['max_tokens']
        async with client.stream('POST', url, headers=headers, json=req) as response:
            if response.status_code in TRANSIENT:
                raise RetryGateway()
            if response.status_code in (400, 413, 422):
                changed = False
                if i < 3 and response.status_code != 413:
                    first = await anext(response.aiter_bytes(), b'')
                    msg = first[:4096].decode(errors='replace').lower()
                    if 'reasoning_effort' in req and re.search(r'reasoning[_ -]effort|thinking[_ -]effort', msg):
                        compatibility['drop'].add('reasoning_effort')
                        emit('model', 'info', '模型网关未接受轻量推理参数，已使用网关默认策略。')
                        changed = True
                    if 'max_tokens' in req and re.search(r'max_tokens|max_completion_tokens', msg):
                        compatibility['drop'].add('max_tokens')
                        compatibility['rename'] = 'max_completion_tokens' in msg and bool(re.search(r'unsupported|not supported|instead', msg))
                        changed = True
                    elif 'max_completion_tokens' in req and 'max_completion_tokens' in msg:
                        compatibility['rename'] = False
                        changed = True
                    if changed:
                        yield None
                        continue
                raise ValueError('模型拒绝了本次请求。请确认模型、上下文及输出设置。')
            response.raise_for_status()  # Do not retry rejected credentials or other hard failures.
            decoder = Decoder()
            async for line in response.aiter_lines():
                msg = decoder.feed(line)
                if msg is not None:
                    yield msg
                    if msg.get('_terminal'):
                        return
            for msg in decoder.finish():
                yield msg
            return


async def _complete(req, url, headers, poll, emit, *, structured=False,
                    idle_timeout=IDLE_TIMEOUT, startup_timeout=START_TIMEOUT,
                    recovery_timeout=RECOVERY_START_TIMEOUT, client_factory=httpx.AsyncClient):
    collected = ''
    thought_count = 0
    recovered = False
    compat = {'drop': set(), 'rename': False}
    timeout = httpx.Timeout(max(idle_timeout, startup_timeout, recovery_timeout) + 5, connect=8)
    async with client_factory(timeout=timeout, trust_env=False, follow_redirects=False) as client:
        for attempt in range(2):
            if attempt and structured:
                collected = ''
            prefix = collected
            follow = bool(prefix) and not structured
            request = dict(req)
            if follow:
                request['messages'] = [*req['messages'], {'role': 'assistant', 'content': prefix[-RECOVERY_TAIL_CHARS:]},
                    {'role': 'user', 'content': '传输中断。紧接上一句，只输出未发送的后续正文，不要重复、不要开场说明。'}]
            if attempt:
                emit('network', 'info', '正在自动续接：已保留收到的正文。' if follow else '模型连接中断，正在自动重试。')
            loop = asyncio.get_running_loop()
            deadline = loop.time() + (recovery_timeout if attempt else startup_timeout)
            stream = _feed(client, request, url, headers, compat, emit)
            iterator_task = None
            last_poll = 0.0
            last_answer_flush = 0.0
            last_thought_flush = 0.0
            done = ''
            boundary = Boundary(prefix if follow else '')
            pieces = []
            pending = []
            pending_thought = []

            def flush(now, *, force=False):
                nonlocal last_answer_flush, last_thought_flush
                if pending and (force or now-last_answer_flush >= FLUSH_INTERVAL):
                    emit('answer', 'delta', ''.join(pending))
                    pending.clear()
                    last_answer_flush = now
                if pending_thought and (force or now-last_thought_flush >= FLUSH_INTERVAL):
                    emit('thinking', 'thought', ''.join(pending_thought))
                    pending_thought.clear()
                    last_thought_flush = now

            def add(text):
                if text:
                    pieces.append(text)
                    if not structured:
                        pending.append(text)

            try:
                while True:
                    now = loop.time()
                    if now-last_poll >= POLL_INTERVAL:
                        poll()
                        duration = loop.time()-now
                        # poll() may wait for the user's pause; don't call that network idle.
                        if duration >= POLL_INTERVAL:
                            deadline += duration
                        last_poll = loop.time()
                    flush(loop.time())
                    if iterator_task is None:
                        iterator_task = asyncio.create_task(anext(stream))
                    remaining = deadline-loop.time()
                    if remaining <= 0 and not iterator_task.done():
                        raise StreamIdle()
                    ready, _ = await asyncio.wait({iterator_task}, timeout=max(0, min(POLL_INTERVAL, remaining, FLUSH_INTERVAL)))
                    if not ready:
                        continue
                    task, iterator_task = iterator_task, None
                    try:
                        msg = task.result()
                    except StopAsyncIteration:
                        break
                    if msg is None:  # Option negotiation is meaningful startup activity.
                        deadline = loop.time() + (recovery_timeout if attempt else startup_timeout)
                        continue
                    text, reason, finish, whole = unpack(msg)
                    if text or reason:
                        deadline = loop.time() + idle_timeout
                    if reason and not structured and thought_count < 64_000:
                        part = reason[:64_000-thought_count]
                        thought_count += len(part)
                        pending_thought.append(part)
                    if text:
                        if pending_thought:
                            flush(loop.time(), force=True)
                        if whole and pieces:
                            text = text[last_overlap(prefix+''.join(pieces), text):]
                        add(boundary.feed(text))
                    if finish:
                        done = finish
                        break
            except StreamIdle:
                done = 'idle'
            except (httpx.TransportError, RetryGateway):
                done = 'disconnect'
            except DisagreeingReplay:
                done = 'ambiguous'
            finally:
                if iterator_task is not None:
                    iterator_task.cancel()
                    with suppress(asyncio.CancelledError, StopAsyncIteration, httpx.TransportError, RetryGateway):
                        await iterator_task
                await stream.aclose()
                if not done == 'ambiguous':
                    try:
                        add(boundary.feed(final=True))
                    except DisagreeingReplay:
                        done = 'ambiguous'
                flush(loop.time(), force=True)
            poll()
            resumed = ''.join(pieces)
            collected = prefix+resumed
            if done in LIMIT:
                return collected, False, True, recovered
            if done in DONE and collected.strip() and (not follow or resumed.strip()):
                return collected, True, False, recovered or bool(attempt)
            if done == 'ambiguous':
                emit('network', 'info', '网关重写了已收到的正文，已保留原回复但未标记完成。')
                break
            if not attempt:
                recovered = True
    return collected, False, False, recovered


def complete_http(p, request, url, headers, poll, emit, *, structured=False):
    """Run a cancellable HTTP exchange from the worker's synchronous graph node."""
    del p
    return asyncio.run(_complete(request, url, headers, poll, emit, structured=structured))
