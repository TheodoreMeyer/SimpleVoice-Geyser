import assert from "node:assert/strict";
import {Event, CallableEvent} from "../../../../web/lib/js/events.js";

assert.equal(Event.LEAVE_VC, "leaveVc");
assert.equal(Event.STATUS_CHANGE, "statusChange");
assert.equal(CallableEvent.ON_JOIN, "onJoin");
console.log("client-events.test.mjs ok");
