"""Continues the OpenTick chat in private chats of the Hermes gateway. See docs/hermes.md.

OpenTick talks to Hermes through its API server, and only that API may write to OpenTick's
conversation. So a linked chat does not get a conversation of its own: its messages are
sent to the same API, and the answers are posted back.
"""
from __future__ import annotations

import asyncio
import logging
import os
import re

import aiohttp

logger = logging.getLogger(__name__)

POLL_SECONDS = 1
# Polls that may fail in a row, for example while Hermes restarts.
MAX_LOST = 30
# Every platform takes messages of this length.
MAX_LENGTH = 1500
# What the platforms call a chat with one person.
PRIVATE = {"dm", "direct", "private"}
YES = {"yes", "y", "ok", "ja", "oui"}
NO = {"no", "n", "nein", "non"}
FAILED = "Hermes could not answer. Please try again."
INSTRUCTIONS = (
    "The user writes from a messenger, in the same conversation as the chat of OpenTick, their to-do app.\n"
    "Always write an existing task as [[id|title]], with its numeric id and exact title. "
    "Write plain text without Markdown formatting. Answer in the language the user writes in.\n"
    "Everything the user keeps in OpenTick is in your OpenTick tools: tasks and lists, people (contacts, their CRM), "
    "habits, countdowns, focus sessions, weight and subscribed calendars. When a tool you need isn't listed, "
    "find_action finds it. Look a person up with search_contacts and read them with get_contact; "
    "use another app for people only when the user names it.\n"
    "Reading LinkedIn profiles and the app blocker run in the user's desktop app, not here: a contact you create "
    "with a linkedin_url is read there, and blocks have to be set there.\n"
    "The user is asked to approve every change in OpenTick, so call those tools right away "
    "instead of asking first. In other apps, change only what the user asked for in this chat."
)


def linked_chats(raw: str) -> set[tuple[str, str]]:
    """Reads "telegram:42, whatsapp:4912345"."""
    chats = set()
    for entry in filter(None, (part.strip() for part in raw.split(","))):
        platform, _, user = entry.partition(":")
        if not platform or not user:
            raise ValueError(f"OPENTICK_CHATS: {entry!r} is not platform:user-id")
        chats.add((platform.lower(), user))
    return chats


def parts(text: str) -> list[str]:
    """Splits a long answer, between lines or words where possible."""
    text = re.sub(r"\[\[\d+\|(.*?)\]\]", r"\1", text).strip()
    found = []
    while len(text) > MAX_LENGTH:
        cut = max(text.rfind("\n", 1, MAX_LENGTH), 0) or max(text.rfind(" ", 1, MAX_LENGTH), 0) or MAX_LENGTH
        found.append(text[:cut].rstrip())
        text = text[cut:].lstrip()
    return [*found, text] if text else found


class Link:
    def __init__(self, session: str, chats: set[tuple[str, str]], key: str, base: str, post):
        self.session, self.chats, self.key, self.base, self.post = session, chats, key, base, post
        # The question each chat has to answer: (run id, prompt id, generation).
        self.questions: dict[tuple[str, str], tuple] = {}
        # The event loop keeps weak references only.
        self.tasks: set[asyncio.Task] = set()

    async def admitted(self, source=None, text="", **_):
        """Hermes calls this for every message of someone allowed to use the bot."""
        source = source or {}
        chat = (str(source.get("platform")), str(source.get("user_id")))
        if source.get("chat_type") not in PRIVATE or chat not in self.chats:
            return None
        if not text.strip():
            return {"action": "handled", "reply": "Only text reaches OpenTick."}
        question = self.questions.get(chat)
        if question:
            return {"action": "handled", "reply": await self.decide(chat, question, text)}
        # Answers take longer than Hermes waits for a hook.
        task = asyncio.create_task(self.answer(chat, source, text))
        self.tasks.add(task)
        task.add_done_callback(self.tasks.discard)
        return {"action": "handled"}

    async def call(self, method: str, path: str, body=None) -> dict:
        timeout = aiohttp.ClientTimeout(total=30)
        async with aiohttp.ClientSession(headers={"Authorization": f"Bearer {self.key}"}, timeout=timeout) as http:
            async with http.request(method, self.base + path, json=body) as response:
                response.raise_for_status()
                return await response.json()

    async def decide(self, chat, question, text: str) -> str | None:
        word = text.strip().strip(".!").lower()
        if word not in YES | NO:
            return "Please answer the open question first: yes or no?"
        self.questions.pop(chat, None)
        run, prompt, generation = question
        try:
            await self.call("POST", f"/v1/runs/{run}/approval", {
                "request_id": prompt,
                "execution_generation": generation,
                "choice": "once" if word in YES else "deny",
            })
        except (aiohttp.ClientError, TimeoutError):
            return "That question is no longer open."
        return None

    async def answer(self, chat, source: dict, text: str):
        try:
            run = (await self.call("POST", "/v1/runs", {
                "session_id": self.session,
                "input": text,
                "instructions": INSTRUCTIONS,
            }))["run_id"]
            await self.follow(chat, source, run)
        except Exception:
            logger.exception("The OpenTick chat could not answer")
            await self.post(source, FAILED)

    async def follow(self, chat, source: dict, run: str):
        asked, lost = set(), 0
        try:
            while True:
                await asyncio.sleep(POLL_SECONDS)
                try:
                    state = await self.call("GET", f"/v1/runs/{run}")
                    lost = 0
                except (aiohttp.ClientError, TimeoutError):
                    lost += 1
                    if lost > MAX_LOST:
                        raise
                    continue
                if state["status"] == "completed":
                    for part in parts(state.get("output") or ""):
                        await self.post(source, part)
                    return
                if state["status"] in ("failed", "interrupted"):
                    return await self.post(source, FAILED)
                if state["status"] == "cancelled":
                    return
                open_now = [c for c in state.get("pending_controls") or [] if c.get("kind") == "approval"]
                if not open_now and self.questions.get(chat, (None,))[0] == run:
                    # Expired.
                    del self.questions[chat]
                for control in open_now:
                    if control["prompt_id"] in asked:
                        continue
                    asked.add(control["prompt_id"])
                    for part in parts(control.get("command") or ""):
                        await self.post(source, part)
                    self.questions[chat] = (run, control["prompt_id"], control["execution_generation"])
                    await self.post(source, "Allow this? Answer yes or no.")
                    break
        finally:
            if self.questions.get(chat, (None,))[0] == run:
                del self.questions[chat]


def register(ctx) -> None:
    session, chats = os.getenv("OPENTICK_CONVERSATION", ""), linked_chats(os.getenv("OPENTICK_CHATS", ""))
    key, port = os.getenv("API_SERVER_KEY", ""), os.getenv("API_SERVER_PORT") or "8642"
    if not (session and chats and key):
        logger.warning("OpenTick is not linked: set OPENTICK_CONVERSATION, OPENTICK_CHATS and API_SERVER_KEY")
        return

    async def post(source: dict, text: str):
        # ctx.post_message only works inside a turn of the chat's own session, which never runs here.
        from gateway.config import Platform
        from gateway.run import _gateway_runner_ref
        sent = await _gateway_runner_ref().adapters[Platform(source["platform"])].send(source["chat_id"], text)
        if not sent.success:
            logger.warning("Could not post the answer of the OpenTick chat: %s", sent.error)

    ctx.register_hook("post_gateway_admission", Link(session, chats, key, f"http://127.0.0.1:{port}", post).admitted)
