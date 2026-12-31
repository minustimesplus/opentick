"""Run in the Python environment of Hermes: python -m unittest integrations/hermes/test_opentick.py"""
import asyncio
import unittest

import opentick
from aiohttp import web
from aiohttp.test_utils import TestServer

OWNER = {"platform": "telegram", "user_id": "42", "chat_id": "42", "chat_type": "dm"}
QUESTION = {"kind": "approval", "prompt_id": "p1", "execution_generation": 3, "command": "Create a task"}


class LinkTest(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        opentick.POLL_SECONDS = 0.01
        self.runs, self.answers, self.posts = [], [], []
        self.state = {"status": "completed", "output": "Added [[12|Buy milk]]."}

        async def start(request):
            self.runs.append(await request.json())
            return web.json_response({"run_id": "r1"}, status=202)

        async def read(_):
            return web.json_response(self.state)

        async def approve(request):
            self.answers.append(await request.json())
            self.state = {"status": "completed", "output": "Done."}
            return web.json_response({})

        app = web.Application()
        app.router.add_post("/v1/runs", start)
        app.router.add_get("/v1/runs/r1", read)
        app.router.add_post("/v1/runs/r1/approval", approve)
        server = TestServer(app)
        await server.start_server()
        self.addAsyncCleanup(server.close)

        async def post(source, text):
            self.posts.append((source["chat_id"], text))

        chats = opentick.linked_chats("telegram:42, whatsapp:49123")
        self.link = opentick.Link("opentick-main", chats, "key", str(server.make_url("")).rstrip("/"), post)

    async def until(self, done):
        async with asyncio.timeout(5):
            while not done():
                await asyncio.sleep(0.01)

    async def test_sends_to_the_conversation_and_posts_the_answer(self):
        self.assertEqual(await self.link.admitted(source=OWNER, text="Add milk"), {"action": "handled"})
        await self.until(lambda: self.posts)
        self.assertEqual((self.runs[0]["session_id"], self.runs[0]["input"]), ("opentick-main", "Add milk"))
        self.assertEqual(self.posts, [("42", "Added Buy milk.")])

    async def test_leaves_everyone_else_alone(self):
        for change in ({"user_id": "7"}, {"platform": "whatsapp"}, {"chat_type": "group"}):
            self.assertIsNone(await self.link.admitted(source=OWNER | change, text="Hi"))
        self.assertEqual(self.runs, [])

    async def test_asks_before_a_change(self):
        for word, choice in (("maybe", None), ("Yes!", "once"), ("no", "deny")):
            self.answers.clear()
            self.posts.clear()
            self.state = {"status": "waiting_for_approval", "pending_controls": [QUESTION]}
            await self.link.admitted(source=OWNER, text="Add milk")
            await self.until(lambda: len(self.posts) == 2)
            reply = await self.link.admitted(source=OWNER, text=word)
            if choice is None:
                self.assertIn("yes or no", reply["reply"])
                self.assertEqual(self.answers, [])
                await self.link.admitted(source=OWNER, text="no")
            else:
                self.assertEqual(self.answers[0]["choice"], choice)
            await self.until(lambda: self.posts[-1][1] == "Done.")
            self.assertEqual(self.link.questions, {})

    async def test_an_expired_question_is_closed(self):
        self.state = {"status": "waiting_for_approval", "pending_controls": [QUESTION]}
        await self.link.admitted(source=OWNER, text="Add milk")
        await self.until(lambda: self.link.questions)
        self.state = {"status": "running", "pending_controls": []}
        await self.until(lambda: not self.link.questions)
        self.state = {"status": "failed"}
        await self.until(lambda: self.posts[-1][1] == opentick.FAILED)

    def test_splits_long_answers(self):
        text = "\n".join(["word " * 50] * 20)
        found = opentick.parts(text)
        self.assertTrue(all(len(p) <= opentick.MAX_LENGTH for p in found))
        self.assertEqual("\n".join(found).split(), text.split())
        self.assertEqual(opentick.parts("x" * 3500), ["x" * 1500, "x" * 1500, "x" * 500])
        with self.assertRaises(ValueError):
            opentick.linked_chats("42")


if __name__ == "__main__":
    unittest.main()
