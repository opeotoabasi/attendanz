# 0040: The class rep's own enrolment photo is trusted

Date: 2027-01-02. Status: accepted (owner's choice).

## Context
Since ADR 0020 nobody approves their own enrolment photo: the rep or an assistant approves everyone else's.
A class often has one rep and no assistants yet, so the rep's photo waited forever with nobody able to approve it,
and their own selfies had nothing to be compared with.

## Decision
- When the rep of a class (not an assistant) sends their enrolment photo, it is approved at once, with the rep recorded as the one who decided.
- A rep's photo already waiting from before this change is approved the next time their app asks for its status (`GET /me/photo`).
- Nobody approves their own photo by hand: `POST /photos/{own id}` is still refused. Assistants' photos still need the rep or another assistant.
- A student can see their own photo (`GET /me/photo/image`, "See my photo" on Me), so they know what their rep sees. It is shown in memory only and never saved on the phone.

## Consequences
- A false rep (anyone can declare themselves rep in a class with no rep, ADR 0028) also gets their photo trusted. The admin removes false reps with `rep_codes.py remove`; their photo stays approved and is deleted with the account or by them.
- A rep's own check-ins still go to review (ADR 0003), reviewed by someone else, so trusting the photo does not let a rep mark themselves present.
