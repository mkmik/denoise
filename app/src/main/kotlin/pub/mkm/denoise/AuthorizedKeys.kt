package pub.mkm.denoise

/** Where sshd looks for the keys that may log in. The commands take $HOME/… when they get no file. */
private const val FILE = $$"f=${1:-$HOME/.ssh/authorized_keys}"

/** Runs [text], one command on each line, with [args] as $1, $2 and so on, whatever shell the user has. */
internal fun script(text: String, vararg args: String) =
    "sh -c ${Mac.quote(text.trimIndent().replace("\n", "; "))} sh ${args.joinToString(" ") { Mac.quote(it) }}"

/**
 * Lets the key [public] log in, too, and calls it [name]. If the key [like] has options in [file],
 * such as from="…", the new one gets the same. Says whether it added something, or null if it can't.
 */
suspend fun Mac.authorize(public: String, name: String, like: String, file: String = ""): Boolean? = run(
    script(
        $$"""
        $$FILE
        umask 077
        mkdir -p "${f%/*}" && touch "$f" || exit 1
        grep -qF -- "$2" "$f" && exit 0
        old=$(grep -v "^[[:space:]]*#" "$f" | grep -F -- "$4" | head -n 1)
        [ -z "$(tail -c 1 "$f")" ] || echo >> "$f"
        printf "%s%s %s\n" "${old%%"$4"*}" "$2" "$3" >> "$f" && echo added
        """,
        file, public, name, like,
    ),
)?.let { it == "added" }

/** Whether [file] has the key [public]. */
suspend fun Mac.lists(public: String, file: String = ""): Boolean = run(
    script(
        $$"""
        $$FILE
        grep -qF -- "$2" "$f"
        """,
        file, public,
    ),
) != null

/** Deletes the key [public] from [file]. Says whether that worked. It writes into the same file, because that can be a link. */
suspend fun Mac.forbid(public: String, file: String = ""): Boolean = run(
    script(
        $$"""
        $$FILE
        [ -n "$2" ] && rest=$(mktemp) || exit 1
        grep -vF -- "$2" "$f" > "$rest"
        [ $? -le 1 ] && cat "$rest" > "$f"
        ok=$?
        rm -f "$rest"
        exit $ok
        """,
        file, public,
    ),
) != null
