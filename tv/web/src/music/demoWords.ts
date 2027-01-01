/** Words for some of the demo's made-up songs, written for it: timed (set out evenly over the song) and plain. */
import { fromText, type Lyrics } from "./lyrics";

const TIMED: Record<string, string> = {
  "paper-weather/2": `
The kettle hums in a borrowed key
And the dial glows like a harbour light
There's a voice from a town I will never see
Reading the shipping news to the night

Kitchen radio, turn it low
Let the window fog and the porridge burn
Kitchen radio, don't you go
I am learning the steps, I am taking my turn

There's flour on the map that we meant to use
And a list on the fridge in your leaning hand
Two odd socks and your gardening shoes
Waiting for spring like a marching band

Kitchen radio, turn it low
There is nobody here but the spoons and me
Kitchen radio, don't you go
Play me the one in the borrowed key`,
  "paper-weather/0": `
Somebody folded the dark away
And left the corner creased
A milk-white line on the edge of day
Is opening up the east

First light, first light
Over the roofs and the washing lines
First light, first light
I was all wrong, but the morning's fine

The bins are out and the cats are in
The baker has chalked his board
I have one glove and a safety pin
And a feeling I can't afford

First light, first light
Come and sit down on the cold back stair
First light, first light
Everything's late and I don't much care`,
  "northbound/1": `
Nine minutes slow since the winter of snow
And nobody climbs up to wind it
We set our hearts by the station clock
And run for the train behind it

Meet me under the hands
Where the pigeons hold their meeting
Meet me under the hands
I'll be the one still eating

You had a case with a broken clasp
And a ticket folded double
I had a speech and I let it pass
It was only going to be trouble

Meet me under the hands
If the board says it's delayed
Nine minutes more, nine minutes more
Is the best deal ever made`,
  "coastlines/2": `
One on the headland, one on the quay
One where the road runs under the sea
Somebody's waving, somebody's warm
Somebody's counting the boats in the storm

Light them up, light them up
Signal fires down the shore
Light them up, light them up
Till we don't need them any more

Salt in the matches and rain in the wood
I'd have come sooner if only I could
Smoke writes a letter the wind cannot read
I got the one word, the word that I need

Light them up, light them up
Signal fires, line by line
Light them up, light them up
I see yours, can you see mine?`,
};
const PLAIN: Record<string, string> = {
  "wildflower-radio/1": `
Left the lid off, came back to find
A parade of ants in a single line
All of them carrying more than they weigh
Singing the song of a Saturday

Honey on the table, honey on the door
Honey on the letter I was answering for
Sticky little fingers, sun going down
Sweetest old trouble in the whole of this town

My neighbour keeps bees in a painted drawer
Says they like jazz and they hate the law
I keep a jar on the windowsill
It has been summer in there, and it's summer still`,
  "live-at-the-boathouse/1": `
August came in with its shirt undone
Owing us money and blaming the sun
We let it stay on the pull-out bed
It drank all the lemonade, slept like the dead

Oh, August, you never could hold a tune
Oh, August, you always leave too soon

(This one's for everybody who rowed here)

It took the good towel, it left us the sand
A phone number fading on the back of a hand
September came by with a broom and a bill
I told her that somebody lives here still`,
};

const two = (n: number): string => (n < 10 ? "0" : "") + n;
/** The words of demo song [id], [ms] long. */
export function demoWords(id: string, ms: number): Lyrics | null {
  if (PLAIN[id]) return fromText(PLAIN[id].trim());
  if (!TIMED[id]) return null;
  const lines = TIMED[id].trim().split("\n"), from = 4000, step = (ms - from - 5000) / lines.length;
  return fromText(lines.map((l, i) => { const s = (from + i * step) / 1000; return `[${two(Math.floor(s / 60))}:${two(Math.floor(s % 60))}.${two(Math.floor((s % 1) * 100))}]${l}`; }).join("\n"));
}
