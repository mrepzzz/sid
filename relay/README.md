# SID relay

The relay lets SID on your Mac or PC change the rules on your children's phones
from anywhere. It's a mailbox: your computer leaves sealed rules for a phone,
and the phone leaves its sealed status for your computer. Everything is
encrypted on the computer and the phone with a key the relay never sees, so the
relay can't read or change anything, and a message sealed for one phone can't be
used on another. Each phone has its own mailbox.

Sofie's messages use the same relay. They are delivered at once: the phone keeps a
line to the relay open instead of asking every minute.

You run your own relay on Cloudflare's free plan. It takes about ten minutes.

## Set it up

1. Create a free account at https://dash.cloudflare.com/sign-up.
2. Install Node.js from https://nodejs.org (the LTS version).
3. In a terminal, in this `relay` folder:

   ```
   npx wrangler login
   npx wrangler kv namespace create BOXES
   ```

   The second command prints an `id`. Put it in `wrangler.toml` in place of
   `REPLACE_WITH_YOUR_KV_ID`.
4. Deploy it:

   ```
   npx wrangler deploy
   ```

   It prints the relay's address, such as `https://sid-relay.yourname.workers.dev`.
   Open it in a browser: it should say "SID relay".

## Use it

1. On your child's phone, unlock SID, and under **Control from a computer**
   enter the relay's address and choose **Turn on**. Copy the link it shows.
2. On your computer, unlock SID, choose **Phones**, then **Add a phone**, and
   paste the link. Send the link to your computer privately (for example, type
   it, or use AirDrop); it works like a key.

An Android phone checks the relay about once a minute. An iPhone checks while
SID is open and now and then in the background, as iOS allows, so changes can
take longer to arrive there.

## Limits of the free plan

Sofie uses a different part of Cloudflare (Durable Objects), which is also in the
free plan and doesn't count toward the limit below.

Cloudflare's free plan allows 1,000 writes a day. Each phone writes its status
when something changes and every ten minutes otherwise, about 150 writes a day,
so one relay serves about five phones. Messages are deleted after 60 days.
