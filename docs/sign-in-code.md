# A one-time code after the password (V82), and a picture before it (V86)

«ورود با کد یک‌بارمصرف»: for the people an administrator ticks, a right password is followed by a six-digit code. This
application makes the code and posts the finished text of the message to **one** address; what carries it to the person, SMS or
e-mail, is the receiver's work. [The picture of digits](#captcha) stands on the same page of the panel. The first half is for whoever runs the panel, [the second](#receiver) for whoever writes the receiver.

## Switching it on

1. Set `APP_OUTBOUND_SECRETS_KEY` ([deployment.md](deployment.md#v82-upgrade)). The credential is stored encrypted with it.
2. Update the tablets. An older app is refused with a message to update, before anything is sent.
3. Open `/otp-settings` and fill the address, the header name, the header value and the text. «ارسال آزمایشی» posts a sample
   code to your own phone number and e-mail address.
4. Choose where it is asked, then tick «ورود با کد» on **one** user and sign in as that person before ticking others.

<a id="scope"></a>
**Where it is asked (V86).** «امنیت ورود» (`/otp-settings`) has one choice for the code and one for the picture, each of them
«هیچ‌کدام», «فقط پنل», «فقط تبلت» or «پنل و تبلت». An installation where the code was on keeps it on for both. The tick stays on the
person: with «فقط پنل» a ticked person signs in on a tablet with the password alone. Below, «switched off» means «هیچ‌کدام».

| Property | Default | |
|---|---|---|
| `APP_LOGIN_OTP_ENABLED` | `true` | `false` asks nobody for a code, whatever the page says |
| `APP_LOGIN_CAPTCHA_ENABLED` | `false` | `true` allows the picture; the page then says where |

**Both are also the way back in.** When messages stop arriving and no administrator can sign in, set the first to `false` and restart.
The page then shows the choice disabled and names the property.

| Rule | |
|---|---|
| The tick needs | a phone number or an e-mail address on the user, and the setting switched on |
| Phone and e-mail | optional, and unique when given; the e-mail without regard to case |
| The user Excel file | the last column, `otpEnabled`: `true` / `false` (also `1` / `0`, «بله» / «خیر», «فعال» / «غیرفعال»), blank is `false`. A `true` meets the rules above, so a row without a phone number and an e-mail address, or any `true` while the setting is off, is refused and its user is not created; the other rows load. An unknown word is refused too, never read as `false` |
| Active administrators | at least one must stay without the tick, or a receiver that is down locks everybody out |
| The text | at most 500 characters, `{code}` exactly once, `{name}` and `{minutes}` if wanted, no other marker |
| The header value | never shown again; an empty box keeps the stored one |

**When the setting is switched off, everybody signs in with the password alone and the ticks stay.** The page says how many
people that is and asks first. Refusing them instead would lock out the very people the setting was changed for. Switching it on
again brings the code back for the same people. A new tick cannot be given while it is off; an existing one can be kept or removed.

## What the person sees

The page after the password names the destination with its middle hidden, counts down, and takes digits from a Persian, Arabic
or Latin keyboard. Nobody is signed in, and no earlier session of theirs is ended, before the right code.

| | |
|---|---|
| A code lives | 2 minutes, for one sign-in, once |
| Wrong answers | five end the sign-in; the password is asked for again |
| Another code | after 60 seconds; the one before it stops working |
| Messages | ten per user per hour, counting only those the receiver took |
| The receiver refuses or is silent | the sign-in is refused and says so at once; there is no background retry, because a late code is useless |
| Another code cannot be sent, for any reason | the first one still works for the rest of its own time, and another may be asked for at once |
| The panel and a tablet | each has its own awaited code |

**Only a sign-in with the server asks for a code.** A session already on a tablet, offline work, its delivery and the integration
API's keys know nothing of it. With the offline lock on, the sign-in that follows it needs the code as any other does.

**Codes are held in memory** and never stored, logged or audited. A restart ends unfinished sign-ins, and the person types the
password again. More than one instance would need a shared store ([roadmap §19](roadmap.md)).

### The tablet's calls

| Call | Answer |
|---|---|
| `POST /api/auth/login` | `202 {"code":"OTP_REQUIRED","challengeId","sentTo","validSeconds","resendSeconds"}` instead of the session. The app must send `X-Client-Features: otp-v1`, else `409` |
| `POST /api/auth/otp` `{"challengeId","otpCode","deviceLabel"?}` | the ordinary sign-in answer |
| `POST /api/auth/otp/resend` `{"challengeId"}` | `202`, as the first |

Refusals carry `code`: `OTP_WRONG_CODE` and `OTP_ENDED` (401), `OTP_TOO_SOON` and `OTP_LIMITED` (429), `OTP_NOT_SENT` (424, not
503, which a tablet reads as «no server»). With device enrolment on, the proof given with the password is what the code finishes;
a code asked for without one opens nothing after enrolment is switched on. A device revoked at the code step gets no other message:
`/otp/resend` answers `OTP_ENDED`, the app returns to the password, and that sign-in says what is wrong with the device.

<a id="captcha"></a>
## The picture of digits (V86)

«کپچا»: five digits in a picture, typed together with the password. Off until both the property and the page say otherwise.

| | |
|---|---|
| Made by | this server, from lines and arcs: no font, no library, no internet |
| Lives | 5 minutes, for one try; every failed sign-in shows a new one |
| Digits | from a Persian, Arabic or Latin keyboard |
| A wrong answer | says so and asks again. It is not a wrong password and does not count towards the lock |
| With the one-time code | the picture first, with the password; then the code |
| A tablet without a connection | cannot sign in anyway; open sessions and offline work never ask |

**Order for tablets: update the app everywhere, then choose «فقط تبلت» or «پنل و تبلت».** An older app is refused with a message to
update. For a start «فقط پنل» is enough: with device enrolment on, an unknown tablet is refused before its password is looked at.
Somebody with poor sight cannot pass the picture alone; that is the cost to weigh before switching it on.

| Call | Answer |
|---|---|
| `POST /api/auth/captcha` (no body) | `{"required": true, "captchaId", "image", "validSeconds"}`, `image` a PNG in Base64; or `{"required": false}`. A server before V86 answers 404, and the app then asks for nothing |
| `POST /api/auth/login` with `captchaId` and `captchaAnswer` as well | the ordinary answer. `400` with `CAPTCHA_REQUIRED`, `CAPTCHA_WRONG` or `CAPTCHA_ENDED`: ask for a new picture. The app sends `captcha-v1` in `X-Client-Features`, else `409` |

What it protects against, and what not: [security.md](security.md#login-captcha).

<a id="receiver"></a>
## For the receiver

One `POST` per code, `Content-Type: application/json; charset=utf-8`, with the registered header:

```json
{
  "phone": "09120000000",
  "content": "کاربر گرامی علی رضایی\nکد ورود شما: 482913\nاعتبار: 2 دقیقه",
  "email": "ali@example.ir",
  "personnelCode": "12345",
  "type": "otp"
}
```

- **All five keys are always present.** `phone`, `email` and `personnelCode` are `null` when the user has none; at least one of
  `phone` and `email` is given. Which one to use, or both, is the receiver's choice.
- `content` is the whole text. Send it as it is: the code is only inside it.
- `type` is the same for every message: `otp`, or what the installation sets in `APP_OTP_TYPE`.
- **Any 2xx means «accepted».** Anything else, a redirect included, or no answer within the webhook timeouts means «not sent», and
  the person is told so. Answer once the message is taken, not once it is delivered.
- `X-Event-Type` is `signin.code`. `X-Event-Id` is new for every message. Two messages for one person a minute apart are two codes; send both.
- **Do not log the body.** It holds a live code beside the person's number.

The address follows the rules of an alarm webhook ([alarms.md](alarms.md)): `APP_ALARM_WEBHOOK_ALLOWED_HOSTS`, when set, names every host allowed,
and without it any host is accepted except a link-local (cloud metadata), unspecified or multicast address. A private address and the
server's own are allowed on purpose, because a plant's message gateway is usually there. To close them, set the list, and
`APP_ALARM_WEBHOOK_REQUIRE_ALLOWED_HOSTS=true` to send nothing while it is empty. Use HTTPS: over plain HTTP the code crosses the network readable.
