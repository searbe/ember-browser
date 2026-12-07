// Runs at document start in every frame. Where the Payment Request API is switched off, this puts an inert
// stand-in in its place so that a page trying to take a payment can be noticed. The stand-in never offers a
// payment method, so pages fall back to their other checkout options.
(function () {
    if (window.PaymentRequest || typeof ddgPaymentRequestObj === 'undefined') return;

    function notify() {
        try {
            ddgPaymentRequestObj.postMessage('paymentRequest');
        } catch (e) {}
    }

    function PaymentRequest(methodData, details) {
        if (!new.target) throw new TypeError("Failed to construct 'PaymentRequest'");
        if (!Array.isArray(methodData) || methodData.length === 0 || !details) {
            throw new TypeError("Failed to construct 'PaymentRequest'");
        }
        notify();
    }

    PaymentRequest.prototype = Object.create(EventTarget.prototype, {
        constructor: { value: PaymentRequest, writable: true, configurable: true },
    });
    PaymentRequest.prototype.canMakePayment = function () {
        return Promise.resolve(false);
    };
    PaymentRequest.prototype.hasEnrolledInstrument = function () {
        return Promise.resolve(false);
    };
    PaymentRequest.prototype.show = function () {
        notify();
        return Promise.reject(new DOMException('The payment method is not supported', 'NotSupportedError'));
    };
    PaymentRequest.prototype.abort = function () {
        return Promise.resolve();
    };

    Object.defineProperty(window, 'PaymentRequest', { value: PaymentRequest, writable: true, configurable: true });
})();
