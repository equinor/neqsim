"""Tests for the Java source change classifier."""

import os
import subprocess
import tempfile
import unittest
from pathlib import Path

from java_source_change_filter import java_code_changed, remove_java_comments


class RemoveJavaCommentsTest(unittest.TestCase):
    """Verify that comments are ignored without changing string or code content."""

    def test_removes_line_and_block_comments(self):
        """Comment-only edits normalize to the same executable source."""
        before = "int value = 2; // old note\n/** old docs */"
        after = "int value = 2; // updated note\n/* updated docs */"
        self.assertEqual(remove_java_comments(before), remove_java_comments(after))

    def test_preserves_comment_markers_in_literals(self):
        """Comment markers inside Java strings and character literals remain code."""
        source = "String url = \"https://example.test/*path*/\"; char slash = '/';"
        self.assertEqual(remove_java_comments(source), source)

    def test_preserves_code_changes(self):
        """Changing an executable token remains detectable."""
        self.assertNotEqual(
            remove_java_comments("int value = 2; // note"),
            remove_java_comments("int value = 3; // note"),
        )

    def test_unterminated_comment_is_not_a_negative_classification(self):
        """Invalid Java must not be treated as documentation-only."""
        with self.assertRaises(ValueError):
            remove_java_comments("class Example {} /* unfinished")

    def test_non_java_whitespace_is_not_normalized(self):
        """Invalid lexical whitespace must remain visible to the classifier."""
        self.assertNotEqual(
            remove_java_comments("class Example {}"),
            remove_java_comments("class Example {}\u00a0"),
        )

    def test_git_diff_classifies_comment_only_changes(self):
        """A committed JavaDoc-only diff remains distinguishable from a code diff."""
        original_directory = os.getcwd()
        with tempfile.TemporaryDirectory() as temporary_directory:
            os.chdir(temporary_directory)
            try:
                subprocess.run(["git", "init", "-q"], check=True)
                subprocess.run(["git", "config", "user.name", "CI Test"], check=True)
                subprocess.run(
                    ["git", "config", "user.email", "ci@example.test"], check=True
                )
                source_path = Path("Example.java")
                source_path.write_text(
                    "/** Original docs */\nclass Example {}\n", encoding="utf-8"
                )
                subprocess.run(["git", "add", "Example.java"], check=True)
                subprocess.run(["git", "commit", "-qm", "base"], check=True)
                base = subprocess.check_output(
                    ["git", "rev-parse", "HEAD"], text=True
                ).strip()

                source_path.write_text(
                    "/** Updated docs */\nclass Example {}\n", encoding="utf-8"
                )
                subprocess.run(["git", "commit", "-qam", "docs"], check=True)
                documentation_head = subprocess.check_output(
                    ["git", "rev-parse", "HEAD"], text=True
                ).strip()
                self.assertFalse(java_code_changed(base, documentation_head))

                source_path.write_text(
                    "/** Updated docs */\nclass Example { int value; }\n",
                    encoding="utf-8",
                )
                subprocess.run(["git", "commit", "-qam", "code"], check=True)
                code_head = subprocess.check_output(
                    ["git", "rev-parse", "HEAD"], text=True
                ).strip()
                self.assertTrue(java_code_changed(base, code_head))

                source_path.write_text(
                    "// \\" "u000a class Hidden {}\\n\n", encoding="utf-8"
                )
                subprocess.run(["git", "commit", "-qam", "unicode"], check=True)
                unicode_head = subprocess.check_output(
                    ["git", "rev-parse", "HEAD"], text=True
                ).strip()
                self.assertTrue(java_code_changed(code_head, unicode_head))

                # A change confined to a Unicode-escaped comment still runs JUnit.
                source_path.write_text(
                    "// \\" "u000a class Other {}\\n\n", encoding="utf-8"
                )
                subprocess.run(["git", "commit", "-qam", "unicode comment"], check=True)
                changed_unicode_head = subprocess.check_output(
                    ["git", "rev-parse", "HEAD"], text=True
                ).strip()
                self.assertTrue(java_code_changed(unicode_head, changed_unicode_head))

                source_path.unlink()
                subprocess.run(["git", "commit", "-qam", "deleted"], check=True)
                deleted_head = subprocess.check_output(
                    ["git", "rev-parse", "HEAD"], text=True
                ).strip()
                self.assertTrue(java_code_changed(changed_unicode_head, deleted_head))
                self.assertTrue(java_code_changed(deleted_head, changed_unicode_head))
            finally:
                os.chdir(original_directory)


if __name__ == "__main__":
    unittest.main()
