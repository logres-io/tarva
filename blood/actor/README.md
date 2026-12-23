# actor (experimental)

Durable actors for [Blood](https://blood-lang.org), kept in your SQLite or PostgreSQL database. An
actor is a small piece of state with an id, such as one order or one account:

- It handles **one message at a time**, however many servers you run.
- Its new state, the messages it sends, its timers and its outside calls are **saved together**, or
  not at all. Nothing leaves before that.
- Its handler **cannot do I/O**. It is a trait method, which Blood keeps pure, so the compiler
  refuses a network call, a file or a clock in it. That is what makes it safe to run again.

Blood is a pre-alpha. This package is young too: do not trust it with anything you cannot lose.

## An order that waits for its payment

```blood
@derive(std.Json, Default)
pub struct Order { step: str }

@derive(std.Json)
pub enum OrderMsg { Place { cents: i64 }, Charged, Expired }

impl actor.Actor<OrderMsg, str> for Order {
    fn kind(_probe: Option<Order>) -> str { "order" }

    fn receive(mut me: Order, message: OrderMsg, mut ctx: actor.Context) -> str fails { actor.Refused } {
        match message {
            .Place { cents } => {
                if me.step != "" { fail actor.Refused { reason: "placed already" } }
                me.step = "charging"
                ctx.effect<i64>("charge", cents)
                ctx.tell<Order, OrderMsg, str>(ctx.id, OrderMsg.Expired, 86_400_000)
            },
            .Charged => { if me.step == "charging" { me.step = "paid" } },
            .Expired => { if me.step == "charging" { me.step = "expired" } },
        }
        me.step.clone()
    }
}
```

Outside calls happen in a layer of your own, and report back with a message:

```blood
pub layer Payments: actor.Effects needs { sql.Db, std.sys.Clock } {
    fn perform(key: str, name: str, payload: str) fails { actor.Failed } {
        // Charge the card here, with `key` as the idempotency key.
        let order = key.split("/")[1]
        actor.tell<Order, OrderMsg, str>(order, OrderMsg.Charged) catch { _ => fail actor.Failed { reason: "database" } }
    }
}
```

| Call | What it does |
|---|---|
| `actor.create_tables()` | Creates the tables if they are missing |
| `actor.call<Order, OrderMsg, str>(id, message)` | Handles the message now, and answers once all of it is saved |
| `actor.tell<Order, OrderMsg, str>(id, message, after_ms)` | Leaves the message for a worker |
| `actor.state<Order, OrderMsg, str>(id)` | Reads the state |
| `actor.work<Order, OrderMsg, str>()` | Delivers one due message. Loop over it in a worker, for each type of actor |
| `actor.work_effects()` | Performs one due outside call, through your `Effects` layer |
| `actor.given_up()` | Lists the messages and calls that were put aside |

`call` and `tell` inside `provide { sql.InTx(tx) }` join your own transaction. To test a handler
without a database, call `receive` with `actor.Context.new(id)`.

## What it promises, and what it does not

- A message changes its actor **once**, even if a worker is killed while handling it.
- An outside call happens **at least once**. A process that stops after charging a card, and before
  saving that it did, charges it again with the same `key`. Use a service that accepts such a key.
- A message that is refused, or cannot be read, is put aside and the next one goes on. So is one that
  stops the worker five times. An outside call is tried five times, with growing pauses.
- A worker that dies holds its actor for up to a minute. `call` does not wait for that.
- An outside call that takes over a minute may be started again by another worker.
- Messages arrive in the order of the clocks of the servers that sent them.
- State is JSON: old rows must still decode after you change the struct.
- A timer cannot be cancelled. Check the state when it arrives, as `Expired` does above.
