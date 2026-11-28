"""
The demo's shared timeline: the music (music.py) and the picture (compose.py) both sit on this grid.

120 BPM, 4/4: one beat = 0.5 s, one bar = 2.0 s. Every section starts on a bar line.
A title-led section spends its first bar (INTRO) on the question: the title shows big in the
centre (downbeat), the screen zooms in from beat 3.5 and lands on the next downbeat.
"""
BPM = 120
BEAT = 60 / BPM          # 0.5 s
BAR = BEAT * 4           # 2.0 s

# section starts, in bars
COUNT_IN = 0             # one bar: stomp-stomp-clap count-in over drifting screens
LAGGY = 1                # 01 "Laggy, stuttery TV apps?"
SERVERS = 5              # 02 "Three servers. Three different apps?"
BRAND = 9                # logo drop: "Meet LumenPlay"
SIGNIN = 11              # 03 "Sign in the easy way"
SUBS = 17                # 04 "No subtitles?"
DETAILS = 21             # 05 "Same movie on two servers?"
LIBRARY = 24             # 06 "Hunting through three libraries?"
CONTROL = 28             # 07 "Do you want to be in control?"
SNOOZE = 33              # 08 "Snoozed?"
END = 37                 # end card
END_BARS = 5
TOTAL_BARS = END + END_BARS
TOTAL = TOTAL_BARS * BAR            # 84.0 s

# title-led sections (each opens with its question in the centre for one bar)
TITLED = [LAGGY, SERVERS, SIGNIN, SUBS, DETAILS, LIBRARY, CONTROL, SNOOZE]
CHAPTERS = [LAGGY, SERVERS, SUBS, LIBRARY, CONTROL]   # chorus landings get the bigger hits

INTRO = BAR             # title-led intro length (s)
ZOOM_AT = 2.5 * BEAT    # the screen starts zooming in (s into the intro, an 8th-note offbeat)


def t(bar, beat=0.0):
    return bar * BAR + beat * BEAT
