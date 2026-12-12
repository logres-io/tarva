<?php

namespace App\Http\Controllers;

use App\Http\Requests\StoreCommentRequest;
use App\Models\Post;
use Illuminate\Http\JsonResponse;
use Illuminate\Support\Facades\DB;

class PostCommentController extends Controller
{
    public function store(StoreCommentRequest $request, Post $post): JsonResponse
    {
        $comment = DB::transaction(function () use ($request, $post) {
            $comment = $post->comments()->create($request->validated());

            $post->update(['last_commented_at' => now()]);

            return $comment;
        });

        return response()->json($comment, 201);
    }
}
