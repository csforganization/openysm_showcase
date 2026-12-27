"""Check the low-load runner without starting a JVM or a display."""

from contextlib import ExitStack, redirect_stderr
from io import StringIO
from pathlib import Path
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import Mock, patch

import compat_matrix
import run


class SingleClient(unittest.TestCase):
    def test_remote_pose_requires_its_own_release_fixture(self):
        for options in ([], ["--first-person"], ["--release-smoke", "--carpet-mod", "carpet.jar"],
                        ["--release-smoke", "--free-camera-smoke"]):
            with self.subTest(options=options):
                self.reject_before_launch(run.main, ["--remote-pose", *options], "--remote-pose requires --release-smoke")

    def test_modded_atlas_requires_completion_and_no_render_errors(self):
        self.reject_before_launch(run.main, ["--release-smoke", "--item-atlas"], "requires --release-smoke and --cfs-mods")
        begin = "[Inventory Particles]: Started linking particle configs for MODDED items...\n"
        work = "[Inventory Particles/Client]: Batching item images...\n"
        done = "[Inventory Particles]: Finished linking particle configs for MODDED items! It took 5 seconds.\n"
        complete = begin + work + done
        self.assertTrue(run.modded_atlas_ready(complete))
        for partial in (begin + work, complete.replace("MODDED", "VANILLA"), work + begin + done,
                        complete + begin, done + work + begin):
            self.assertFalse(run.modded_atlas_ready(partial))
        for error in ("[Inventory Particles/Client]: Failed to execute task:",
                      "Canceled linking particle configs for MODDED items.",
                      "Failed to link particle configs for MODDED items:",
                      "java.lang.IllegalStateException: PreparedFrame already in use"):
            with self.subTest(error=error), self.assertRaisesRegex(RuntimeError, "atlas failure"):
                run.modded_atlas_ready(complete + error)

    def test_save_must_finish_after_shutdown_and_without_a_crash(self):
        stop = "[12:20:34] [Server thread/INFO]: Stopping server\n"
        saved = "[12:20:35] [Server thread/INFO]: ThreadedAnvilChunkStorage: All dimensions are saved\n"
        self.assertTrue(run.saved_on_shutdown(saved + stop + saved))
        for log in (saved, stop, saved + stop, stop + saved + stop,
                    "Exception in server tick loop\n" + stop + saved,
                    "Encountered an unexpected exception\n" + stop + saved,
                    stop + saved + "Exception stopping the server\n"):
            with self.subTest(log=log):
                self.assertFalse(run.saved_on_shutdown(log))

    def reject_before_launch(self, entry, args, reason):
        errors = StringIO()
        with patch("sys.argv", ["probe", *args]), redirect_stderr(errors), \
                patch("os.execvpe") as unshare, patch("subprocess.Popen") as popen:
            with self.assertRaises(SystemExit) as result:
                entry()
            self.assertEqual(result.exception.code, 2)
            self.assertIn(reason, errors.getvalue())
            unshare.assert_not_called()
            popen.assert_not_called()

    @patch.dict("os.environ", {"OPENYSM_TEST_SERIAL": "0"})
    def test_reject_multiplayer_before_launching_anything(self):
        for scenario in ([], ["--bind-smoke"], ["--stress-rounds", "3"], ["--experience"]):
            with self.subTest(scenario=scenario):
                self.reject_before_launch(run.main, ["--single-client", *scenario], "multiple simultaneous clients")
                self.reject_before_launch(run.main, ["--two-clients", *scenario], "more than two simultaneous clients")

    def test_handshake_keeps_the_delayed_viewer_at_each_limit(self):
        for single, pair, expected in ((True, False, ("ViewerA",)), (False, True, ("Publisher", "ViewerA")),
                                       (False, False, run.ROLES)):
            args = SimpleNamespace(appearance_handshake="late-policy", single_client=single, two_clients=pair,
                                   lod_player_smoke=False, crowd_bench=None, stress_rounds=None)
            self.assertEqual(run.scenario_roles(args), expected)
        self.reject_before_launch(run.main, ["--single-client", "--appearance-handshake", "late-policy",
                                             "--player-cache"], "needs a publication scenario")

    def test_saved_looks_never_launch_a_pre_baseline_upgrade(self):
        self.reject_before_launch(run.main, ["--check-recovery"], "requires --restart-looks")
        self.reject_before_launch(run.main, ["--restart-looks"], "requires standalone split JARs")
        for removed in (["--upgrade-from", "client", "server"], ["--migrate-policy"]):
            self.reject_before_launch(run.main, ["--release-smoke", *removed], "unrecognized arguments")

    def test_isolate_timing_and_renderer_probes(self):
        for option in (["--limit-catch-up"], ["--hmi-mod", "items.jar"]):
            with self.subTest(option=option):
                self.reject_before_launch(run.main, ["--release-smoke", *option], "requires --first-person")

    @patch.dict("os.environ", {"OPENYSM_TEST_SERIAL": "1"})
    def test_environment_applies_to_scenarios_and_matrix(self):
        self.reject_before_launch(run.main, ["--actions"], "multiple simultaneous clients")
        self.reject_before_launch(run.main, ["--two-clients", "--release-smoke"], "Cannot combine")
        self.reject_before_launch(compat_matrix.main, ["--client", "x", "--server", "y", "--max-workers", "2"],
                                  "requires --max-workers 1")

    def test_waits_for_exit_and_preserves_other_options(self):
        with tempfile.TemporaryDirectory() as folder, ExitStack() as stack:
            directory = Path(folder)
            options = directory / "options.txt"
            options.write_text("renderDistance:3\nmaxFps:60\n")
            env = {"OPENYSM_TEST_SERIAL": "1"}

            def launch(*args):
                return run.start(stack, ["java", *args], directory, directory / "process.log", env)

            server, first, second = Mock(), Mock(), Mock()
            server.poll.return_value = second.poll.return_value = 0
            first.poll.return_value = None
            with patch("run.subprocess.Popen", side_effect=[server, first, second]) as popen:
                launch("nogui")
                self.assertIn("maxFps:60", options.read_text())
                self.assertIs(first, launch("--username", "Publisher"))
                with self.assertRaisesRegex(RuntimeError, "second game client"):
                    launch("--username", "ViewerA")
                self.assertEqual(popen.call_count, 2)
                first.poll.return_value = 0
                self.assertIs(second, launch("--username", "ViewerA"))
                self.assertEqual(options.read_text(), "renderDistance:3\nmaxFps:10\n")

    def test_pair_cap_counts_live_clients_and_releases_slots(self):
        with tempfile.TemporaryDirectory() as folder, ExitStack() as stack:
            directory = Path(folder)
            first, second, replacement = Mock(), Mock(), Mock()
            first.poll.return_value = second.poll.return_value = None
            replacement.poll.return_value = 0

            def launch(name):
                return run.start(stack, ["java", "--username", name], directory, directory / (name + ".log"),
                                 {"OPENYSM_TEST_PAIR": "1"})

            with patch("run.subprocess.Popen", side_effect=[first, second, replacement]) as popen:
                self.assertIs(first, launch("Publisher"))
                self.assertIs(second, launch("ViewerA"))
                with self.assertRaisesRegex(RuntimeError, "third game client"):
                    launch("ViewerB")
                self.assertEqual(popen.call_count, 2)
                second.poll.return_value = 0
                self.assertIs(replacement, launch("ViewerB"))
                self.assertEqual((directory / "options.txt").read_text(), "maxFps:10\n")
                first.poll.return_value = 0

    def test_checkout_guard_releases_and_prevents_overlapping_commands(self):
        checkout = tempfile.TemporaryDirectory()
        self.addCleanup(checkout.cleanup)
        location = patch.object(run, "__file__", str(Path(checkout.name) / "run.py"))
        location.start()
        self.addCleanup(location.stop)
        for first, second in ((True, True), (False, True), (True, False)):
            with self.subTest(first=first, second=second), ExitStack() as running:
                run.reserve_runner(running, first)
                with ExitStack() as concurrent, self.assertRaisesRegex(RuntimeError, "cannot overlap"):
                    run.reserve_runner(concurrent, second)
        with ExitStack() as explicitly_parallel:
            run.reserve_runner(explicitly_parallel, False)
            run.reserve_runner(explicitly_parallel, False)


if __name__ == "__main__":
    unittest.main()
