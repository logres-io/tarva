<?php

namespace App\Http\Controllers;

use App\Models\Post;
use Illuminate\Contracts\Pagination\LengthAwarePaginator;

class PostController extends Controller
{
    /**
     * @return LengthAwarePaginator<int, Post>
     */
    public function index(): LengthAwarePaginator
    {
        return Post::with('user')
            ->withCount('comments')
            ->whereNotNull('published_at')
            ->latest('published_at')
            ->paginate(15);
    }

    public function show(Post $post): Post
    {
        return $post;
    }
}
