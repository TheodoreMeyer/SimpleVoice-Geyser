import assert from "node:assert/strict";
import {Event, CallableEvent} from "../../../../web/lib/js/events.js";
import {SvgClient} from "../../../../web/lib/js/client.js";

assert.equal(Event.LEAVE_VC, "leaveVc");
assert.equal(Event.STATUS_CHANGE, "statusChange");
assert.equal(CallableEvent.ON_JOIN, "onJoin");
assert.equal(SvgClient.Event.LEAVE_VC, Event.LEAVE_VC);
assert.equal(SvgClient.CallableEvent.ON_JOIN, CallableEvent.ON_JOIN);

const client = new SvgClient();
let saw = false;
client.registerEvent("notARealEvent", () => {
    saw = true;
});
client.callEvent("notARealEvent", {});
assert.equal(saw, false, "raw strings must not register as public events");

console.log("client-events.test.mjs ok");
