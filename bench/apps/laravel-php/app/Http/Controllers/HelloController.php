<?php

namespace App\Http\Controllers;

use Illuminate\Http\JsonResponse;
use Illuminate\Http\Response;

class HelloController extends Controller
{
    public function text(): Response
    {
        return response('Hello World')->header('Content-Type', 'text/plain');
    }

    public function json(): JsonResponse
    {
        return response()->json(['message' => 'Hello World']);
    }

    public function echo(string $name, string $number): Response
    {
        return response("name={$name} number={$number}")->header('Content-Type', 'text/plain');
    }
}
