use laravel::prelude::*;

pub async fn show(Params((name, number)): Params<(String, u64)>) -> String {
    format!("name={name} number={number}")
}
