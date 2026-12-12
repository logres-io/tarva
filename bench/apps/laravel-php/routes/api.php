<?php

use App\Http\Controllers\HelloController;
use App\Http\Controllers\PostCommentController;
use App\Http\Controllers\PostController;
use Illuminate\Support\Facades\Route;

Route::get('/text', [HelloController::class, 'text']);
Route::get('/json', [HelloController::class, 'json']);
Route::get('/echo/{name}/{number}', [HelloController::class, 'echo'])->whereNumber('number');

Route::get('/posts', [PostController::class, 'index']);
Route::get('/posts/{post}', [PostController::class, 'show']);
Route::post('/posts/{post}/comments', [PostCommentController::class, 'store']);
