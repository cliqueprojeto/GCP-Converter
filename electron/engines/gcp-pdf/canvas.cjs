'use strict';

// The shared bundle also exposes operations that only inspect document bytes.
// Load the native canvas when an operation actually needs it.
module.exports = new Proxy(Object.create(null), {
  get(_target, property) {
    return require('@napi-rs/canvas')[property];
  }
});
