# The big picture

You don't need this part to use denoise. It is for people who want to know how
it works, or who want to change it.

## The Mac does the work

Your programs run on the Mac, not on the phone. denoise only shows them.

Two programs on the Mac make this possible. dense uses them, too:

- **den** runs one program and keeps its terminal. It goes on when nobody looks.
- **dennet** remembers which Spaces and tabs there are.

dense stores nothing itself. So a second app can show the same things, and
nothing has to be copied or kept in sync. denoise is that second app.

## One connection for everything

<svg class="diagram" viewBox="0 0 640 235" role="img" aria-label="denoise on the phone connects over SSH to sshd on the Mac. sshd reaches dennet and the dens there. The Mac can reach dennet and the dens on another machine, also over SSH." font-family="sans-serif" font-size="14" fill="currentColor" stroke="none">
<g fill="none" stroke="currentColor" stroke-width="1.5">
<rect x="10" y="40" width="130" height="150" rx="10"/><rect x="250" y="40" width="190" height="150" rx="10"/><rect x="530" y="40" width="100" height="150" rx="10" stroke-dasharray="5 4"/>
<rect x="25" y="95" width="100" height="40" rx="6"/><rect x="262" y="95" width="60" height="40" rx="6"/><rect x="362" y="65" width="66" height="36" rx="6"/><rect x="362" y="130" width="66" height="36" rx="6"/>
<rect x="545" y="65" width="70" height="36" rx="6"/><rect x="545" y="130" width="70" height="36" rx="6"/>
<path d="M125 115H259M322 108L359 86M322 122L359 145"/><path d="M440 115H527" stroke-dasharray="5 4"/>
<path d="M252 110l7 5-7 5M351 85h8l-4 7M355 138l4 7h-8M520 110l7 5-7 5"/>
</g>
<g text-anchor="middle">
<text x="75" y="28" font-weight="bold">Phone</text><text x="345" y="28" font-weight="bold">Mac</text><text x="580" y="28" font-weight="bold">A Host</text>
<text x="75" y="120">denoise</text><text x="292" y="120">sshd</text><text x="395" y="88">dennet</text><text x="395" y="153">dens</text><text x="580" y="88">dennet</text><text x="580" y="153">dens</text>
<text x="195" y="105">SSH</text><text x="484" y="105">SSH</text>
</g>
</svg>

denoise opens one SSH connection to the Mac. Through it, it talks to dennet and
to the dens. With several machines, it does this for each of them.

Your Mac can also know other machines, called Hosts. denoise reaches those
through the Mac.

## Read on

| to learn | read |
|---|---|
| how denoise reaches the Mac, and stays connected | [The connection](connection.md) |
| where the list of Spaces comes from | [Spaces and state](state.md) |
| how a terminal gets on the phone, and how wide it is | [Terminals](terminals.md) |
| how the other tabs work | [Panels and web pages](panels-and-web.md) |
| how speech becomes text | [Dictation](dictation.md) |
| what protects your Mac | [Security](security.md) |

## What it is made of

| part | choice | why |
|---|---|---|
| App | Kotlin and Jetpack Compose | The normal way to write Android apps |
| Terminal | libghostty-vt, through JNI | The same engine as dense |
| SSH | ConnectBot's `cbssh` | Written in Kotlin, active, Apache 2.0 |
| HTTP | OkHttp, over an SSH channel | It takes custom sockets, and speaks HTTP/2 without TLS, as dennet does |
| Web tabs | Android's WebView | It is there already |
| Dictation | Ribbon 1 or Parakeet, with sherpa-onnx | They run on the phone |
| Reading aloud | Supertonic 3, with sherpa-onnx | It runs on the phone, and says numbers and names right |
