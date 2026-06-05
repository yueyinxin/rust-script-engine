//! JavaScript 运行时封装
//!
//! 基于 rquickjs 提供 ES5/ES6/ES2023 支持

use rquickjs::{Context, Runtime, Result, Value};
use std::sync::Arc;
use once_cell::sync::OnceCell;

static RUNTIME: OnceCell<Arc<Runtime>> = OnceCell::new();

pub fn get_runtime() -> Arc<Runtime> {
    RUNTIME
        .get_or_init(|| Arc::new(Runtime::new().unwrap()))
        .clone()
}

pub struct ScriptExecutor {
    runtime: Arc<Runtime>,
}

impl ScriptExecutor {
    pub fn new() -> Self {
        Self {
            runtime: get_runtime(),
        }
    }

    /// 执行 JavaScript 代码
    pub fn execute(&self, code: &str) -> Result<String> {
        let ctx = Context::full(&*self.runtime)?;
        let result = ctx.with(|ctx| -> Result<String> {
            ctx.globals().set("__version", env!("CARGO_PKG_VERSION"))?;

            // 注册所有 JS API
            crate::bridge::JsApi::register(&ctx)?;
            crate::bridge::EngineApi::register(&ctx)?;

            // 执行代码
            let value: Value = ctx.eval(code)?;

            // 转换结果为字符串
            let str_val = ctx.json_stringify(value)?;
            match str_val {
                Some(s) => {
                    let raw: String = s.to_string()?;
                    // json_stringify 给字符串加引号，去掉
                    if raw.starts_with('"') && raw.ends_with('"') && raw.len() >= 2 {
                        let inner = &raw[1..raw.len() - 1];
                        Ok(inner
                            .replace("\\n", "\n")
                            .replace("\\t", "\t")
                            .replace("\\\\", "\\")
                            .replace("\\\"", "\""))
                    } else {
                        Ok(raw)
                    }
                }
                None => Ok("null".to_string()),
            }
        })?;
        Ok(result)
    }

    /// 评估表达式并返回布尔值
    pub fn eval_bool(&self, code: &str) -> Result<bool> {
        let ctx = Context::full(&*self.runtime)?;
        ctx.with(|ctx| {
            let result: bool = ctx.eval(code)?;
            Ok(result)
        })
    }
}

impl Default for ScriptExecutor {
    fn default() -> Self {
        Self::new()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_basic() {
        let executor = ScriptExecutor::new();
        let result = executor.execute("var x = 10; x + 5;");
        assert!(result.is_ok());
        assert_eq!(result.unwrap(), "15");
    }
}
