# 0027: Joining without a school email

Date: 2026-12-13. Status: accepted by the project owner.

**Context:** some students have no school email, which is how accounts, matric numbers and
classes were decided (ADR 0002, 0013).

## Decision

- "No school email?" asks for name, matric number (typed), any email and a photo, with the
  usual consent. The email is proven by the one-time code. The class must already have a rep.
- The account is in no class and can do nothing until the class rep or an assistant approves
  it once, comparing the photo by eye. Approval gives it the matric number and class and
  approves the photo. Refusal deletes the account and photo; so do 30 days without a decision.
- Two accounts claiming one matric number are never merged by themselves. If a school-email
  account arrives for a number already held, it goes to the rep, who can move the number to
  it. A typed number can never take over a school-email account.
- Codes to outside addresses are capped per hour, so the server cannot be used to flood them.

## Trade-off

The matric number is only as good as the rep's check. The rep knows the faces; nothing else
verifies it.
