// JavaScript Polyfills for ES6+ features
// 添加 Promise 支持

if (typeof Promise === 'undefined') {
    // 简单的 Promise 实现
    globalThis.Promise = function(executor) {
        this.state = 'pending';
        this.value = undefined;
        this.reason = undefined;
        this.onFulfilled = [];
        this.onRejected = [];

        const resolve = (value) => {
            if (this.state === 'pending') {
                this.state = 'fulfilled';
                this.value = value;
                this.onFulfilled.forEach(fn => fn(this.value));
            }
        };

        const reject = (reason) => {
            if (this.state === 'pending') {
                this.state = 'rejected';
                this.reason = reason;
                this.onRejected.forEach(fn => fn(this.reason));
            }
        };

        try {
            executor(resolve, reject);
        } catch (e) {
            reject(e);
        }
    };

    Promise.prototype.then = function(onFulfilled, onRejected) {
        return new Promise((resolve, reject) => {
            const handle = (callback, value) => {
                try {
                    const result = callback ? callback(value) : value;
                    resolve(result);
                } catch (e) {
                    reject(e);
                }
            };

            if (this.state === 'fulfilled') {
                handle(onFulfilled, this.value);
            } else if (this.state === 'rejected') {
                handle(onRejected, this.reason);
            } else {
                this.onFulfilled.push((v) => handle(onFulfilled, v));
                this.onRejected.push((v) => handle(onRejected, v));
            }
        });
    };

    Promise.prototype.catch = function(onRejected) {
        return this.then(null, onRejected);
    };
}

// async/await 辅助函数
globalThis.async = function(fn) {
    return function() {
        return Promise.resolve(fn.apply(this, arguments));
    };
};

globalThis.await = function(promise) {
    // QuickJS 在同步上下文中不能真正 await
    // 这里返回一个占位符，实际需要引擎层面支持
    return promise;
};
